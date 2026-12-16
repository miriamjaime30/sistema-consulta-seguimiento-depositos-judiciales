# Despliegue de la demostración académica pública

> Demostración académica. No es un sistema oficial ni debe utilizarse para operaciones judiciales reales.

Una VM Ubuntu 24.04 con Docker Engine y el plugin Compose. Solo datos sintéticos. Fuera de alcance:
SIJ, Banco de la Nación, notifications-service, Redis cache-aside, Grafana/Loki/OpenTelemetry.

Los valores entre `<…>` (dominio, IP de administración, usuario de la VM, datos del administrador, destino de
las copias) son **decisiones pendientes del responsable del despliegue**: este documento no los fija.

## Arquitectura

| Red | `internal` | Servicios | Motivo |
|---|---|---|---|
| `edge` | no | caddy | Publica 80/443 y sale a Internet para ACME |
| `frontdoor` (172.30.10.0/29, dinámicas 172.30.10.4/30) | sí | caddy (.2), api-gateway (.3), frontend | Caddy solo alcanza gateway y estáticos |
| `app` (172.30.20.0/28, dinámicas 172.30.20.8/29) | sí | api-gateway (.2), identity, judicial, reports | Enrutado interno y JWKS |
| `data` (172.30.30.0/27) | sí | identity, judicial, reports, postgres, redis, rabbitmq | Datos sin acceso desde el borde |

Las IP fijas (.2/.3 de `frontdoor`, .2 de `app`) quedan **fuera** del `ip_range`: Docker solo asigna IP
dinámicas dentro del rango, así que ningún contenedor que arranque antes puede ocupar la IP de Caddy o del
gateway, de las que dependen las listas de confianza (`check_compose.py` y `run-network-tests.sh`).

- Solo `caddy` tiene `ports`. Actuator y `/.well-known/*` se bloquean en Caddy (404).
- IP original del cliente: Caddy reemplaza `X-Real-IP` con la IP del par TCP; el gateway la reenvía **solo si
  el par es Caddy** (`APP_SECURITY_REALIP_TRUSTEDPROXIES=172.30.10.2`, IP literales; de cualquier otro par la
  elimina; sin valor, la elimina siempre) e identity la usa con `RemoteIpValve`
  (`remote-ip-header=X-Real-IP`, solo confía en 172.30.20.2).
  El gateway no tiene `trusted-proxies`: con Spring Cloud Gateway 5 (CVE-2025-41235) descarta el
  `X-Forwarded-For` entrante y, aun con un proxy de confianza, solo conservaría entradas de confianza.
- Límite por IP real en Caddy (`github.com/mholt/caddy-ratelimit`, commit fijado): login 10/min,
  refresh 30/min, recuperación 5/15 min. Responde 429 con `Retry-After`.
- Eventos: judicial-service publica en `scs.judicial.events` con `Jackson2JsonMessageConverter` (cabecera
  `__TypeId__` con su propia clase). reports-service recibe el cuerpo sin convertir (`RawBodyMessageConverter`),
  lo persiste y lo valida él mismo; no depende de esa cabecera.

## 1. Preparación de Ubuntu 24.04

Como usuario administrador de la VM (`<usuario_vm>`), con acceso por SSH con clave pública:

```bash
sudo apt-get update && sudo apt-get -y upgrade
sudo apt-get install -y ca-certificates curl git openssl unattended-upgrades
sudo timedatectl set-ntp true && timedatectl status | grep -E 'synchronized|NTP'   # ACME y JWT exigen hora correcta
# SSH solo con clave (tras comprobar que se puede entrar con la clave):
printf 'PasswordAuthentication no\nKbdInteractiveAuthentication no\nPermitRootLogin no\n' | \
  sudo tee /etc/ssh/sshd_config.d/90-scs.conf >/dev/null
sudo sshd -t && sudo systemctl reload ssh
```

### Docker Engine y plugin Compose (repositorio oficial de Docker)

```bash
for p in docker.io docker-doc docker-compose docker-compose-v2 podman-docker containerd runc; do
  sudo apt-get remove -y "$p" 2>/dev/null || true; done
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
sudo chmod a+r /etc/apt/keyrings/docker.asc
gpg --show-keys --with-fingerprint /etc/apt/keyrings/docker.asc | grep -i '9DC8 5822 9FC7 DD38 854A  E2D8 8D81 803C 0EBF CD88'  # debe coincidir
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo "$VERSION_CODENAME") stable" | \
  sudo tee /etc/apt/sources.list.d/docker.list >/dev/null
sudo apt-get update
sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo systemctl enable --now docker
docker --version && docker compose version
```

No añadir `<usuario_vm>` al grupo `docker` (equivale a root): los comandos de este documento se ejecutan con
`sudo`. Si se decide lo contrario, anotarlo.

### Firewall: NSG de Azure y ufw

Reglas de entrada del NSG (la decisión de rango de origen para SSH es del responsable):

| Prioridad | Puerto | Origen | Acción |
|---|---|---|---|
| 100 | TCP 22 | `<IP_ADMIN>/32` | Permitir |
| 110 | TCP 80 | Internet | Permitir (redirección a HTTPS y desafío ACME HTTP-01) |
| 120 | TCP 443 | Internet | Permitir |
| — | resto (incluidos 5432, 6379, 5672, 8080) | cualquiera | Denegar (regla por defecto) |

Docker inserta sus propias reglas de iptables para los puertos publicados y **no pasa por ufw**: ufw no
protege `80/443` ni ningún otro puerto publicado por un contenedor. El control real es (1) que solo `caddy`
publica puertos (`check-compose.sh` lo verifica) y (2) el NSG. ufw es una segunda capa para los servicios del
host (SSH):

```bash
sudo ufw default deny incoming && sudo ufw default allow outgoing
sudo ufw allow from <IP_ADMIN> to any port 22 proto tcp
sudo ufw allow 80/tcp && sudo ufw allow 443/tcp
sudo ufw enable && sudo ufw status verbose
```

## 2. DNS y `SCS_SITE_ADDRESS`

1. Asignar a la VM una **IP pública estática** (en Azure, SKU Standard, asignación estática).
2. En el DNS del dominio elegido (`<DOMINIO>`), crear un registro `A` → IP pública. Crear `AAAA` solo si la VM
   tiene IPv6 público configurado; un `AAAA` que apunte a otra máquina hace fallar ACME.
3. Comprobar la propagación antes de arrancar Caddy:
   `dig +short A <DOMINIO>` (debe devolver la IP pública) y `dig +short AAAA <DOMINIO>` (vacío o la IPv6 de la VM).
4. En `demo.env`: `SCS_SITE_ADDRESS=<DOMINIO>`, **sin** esquema ni barra (`demo.ejemplo.org`, no
   `https://…`). Compose deriva `CORS_ALLOWED_ORIGINS=https://<DOMINIO>`.

## 3. Imágenes (se construyen fuera de la VM, desde un commit limpio)

Imágenes base fijadas por digest (índice multiplataforma verificado el 2026-12-15 con
`docker buildx imagetools inspect --raw <ref> | sha256sum`):

| Dockerfile | Referencia | Manifiesto `linux/amd64` |
|---|---|---|
| `Dockerfile.backend` | `eclipse-temurin:21-jre-jammy@sha256:a1f290685211bdddc1bae17d9de360807e6e2c21db84111d9420416786905e9c` | `sha256:9e5b452b9c76fa3d7bc9b641e628ac017c100159545afc1edaba3e4787480c05` (21.0.13.1_2-jre-jammy) |
| `frontend/Dockerfile` | `nginx/nginx-unprivileged:1.30-alpine3.24@sha256:4d4a6da0f8f556d28219a23cf9560936a6c340575989adb5446e56847bf74829` | `sha256:71d2ce6de87c7c4ead9f956db54d6002bf9eb4c60041ad49e4dc7c6fc659a2bc` (USER 101) |
| `deploy/demo/caddy/Dockerfile` | constructor y base por digest (ver `ARG`) | — |
| `compose.demo.yaml` | postgres, redis, rabbitmq por digest | — |

Para actualizar una base: `docker buildx imagetools inspect <imagen>:<etiqueta>`, comprobar la plataforma de la
VM en la lista y que `--raw | sha256sum` coincide con el digest, cambiar el `FROM` y repetir las pruebas.

En la máquina de construcción (Docker con buildx; si su arquitectura no es la de la VM, añadir
`--platform linux/amd64` —o la de la VM— a cada `docker build`):

```bash
git clone <URL_REPO> scs && cd scs && git checkout <SHA_AUTORIZADO>
test -z "$(git status --porcelain --untracked-files=all)" || { echo "checkout no limpio"; exit 1; }
SHA=$(git rev-parse --short=12 HEAD)
(cd services/identity-service && ./mvnw -B verify) # ídem judicial-service, reports-service, api-gateway
(cd frontend && npm ci && npm run build)            # sin VITE_API_URL: la API es del mismo origen (/api/v1)
for s in identity-service judicial-service reports-service api-gateway; do
  docker build -f Dockerfile.backend --build-arg SERVICE=$s -t scs/$s:$SHA services/$s   # contexto = módulo (copia target/*.jar)
done
docker build -t scs/frontend:$SHA frontend
docker build -t scs/caddy-ratelimit:$SHA deploy/demo/caddy
IMGS="scs/identity-service:$SHA scs/judicial-service:$SHA scs/reports-service:$SHA scs/api-gateway:$SHA scs/frontend:$SHA scs/caddy-ratelimit:$SHA"
for i in $IMGS; do echo "$i $(docker image inspect --format '{{.Id}}' $i)"; done > ids-$SHA.txt
docker save $IMGS | gzip > scs-demo-$SHA.tar.gz && sha256sum scs-demo-$SHA.tar.gz > scs-demo-$SHA.tar.gz.sha256
scp scs-demo-$SHA.tar.gz scs-demo-$SHA.tar.gz.sha256 ids-$SHA.txt <usuario_vm>@<DOMINIO_O_IP>:
```

En la VM:

```bash
sha256sum -c scs-demo-$SHA.tar.gz.sha256
gunzip -c scs-demo-$SHA.tar.gz | sudo docker load
while read -r i id; do [ "$(sudo docker image inspect --format '{{.Id}}' "$i")" = "$id" ] && echo "OK $i" || echo "DISTINTO $i"; done < ids-$SHA.txt
```

`SCS_IMAGE_TAG` y `SCS_CADDY_IMAGE_TAG` = `$SHA`. Compose no construye nada (`image:` sin `build:`).

### Archivos del repositorio en la VM

Compose monta desde el checkout los scripts de PostgreSQL y la configuración de Redis/RabbitMQ. Usar el
**mismo commit** que las imágenes:

```bash
sudo install -d -o root -g root -m 0755 /opt/scs
sudo git clone <URL_REPO> /opt/scs/app && cd /opt/scs/app && sudo git checkout <SHA_AUTORIZADO>
test -z "$(sudo git status --porcelain)" && git rev-parse --short=12 HEAD     # = $SHA
sudo chown root:root docker/postgres/00-load-secrets.sh docker/postgres/01-init-databases.sql \
  docker/postgres/99-verify-and-clear.sh docker/postgres/scs-init-recovery.sh
sudo chmod 0444 docker/postgres/00-load-secrets.sh docker/postgres/01-init-databases.sql \
  docker/postgres/99-verify-and-clear.sh docker/postgres/scs-init-recovery.sh   # SIN bit de ejecución
ls -l docker/postgres/*.sh docker/postgres/*.sql                                 # -r--r--r-- root root
```

## 4. Secretos (en la VM, nunca en el repositorio)

Directorio `/opt/scs/secrets` (`root:root 0700`). Cada archivo se monta individualmente; el modo del
directorio no afecta a los contenedores. Compose no aplica `uid`/`gid`/`mode` a secretos de archivo:
se fijan en el host. Generar valores en la VM con `printf '%s'` (sin salto final ni CRLF).

| Archivo en el host | Destino en el contenedor | Propietario:grupo | Modo | Lo leen |
|---|---|---|---|---|
| `postgres_superuser_password` | `/run/secrets/postgres_superuser_password` | `0:0` | 0400 | entrypoint de postgres (root) |
| `identity_db_admin_password` | postgres: igual; identity: `IDENTITY_DB_ADMIN_PASSWORD` | `70:10001` | 0440 | postgres (70), identity (10001) |
| `identity_db_password` | postgres: igual; identity/bootstrap: `IDENTITY_DB_PASSWORD` | `70:10001` | 0440 | postgres, identity |
| `judicial_db_admin_password` | postgres: igual; judicial: `spring.flyway.password` | `70:10001` | 0440 | postgres, judicial |
| `judicial_db_password` | postgres: igual; judicial: `spring.datasource.password` | `70:10001` | 0440 | postgres, judicial |
| `reports_db_admin_password` | postgres | `70:70` | 0400 | postgres |
| `reports_db_migrator_password` | postgres: igual; reports: `SPRING_FLYWAY_PASSWORD` | `70:10001` | 0440 | postgres, reports |
| `reports_db_password` | postgres: igual; reports: `SPRING_DATASOURCE_PASSWORD` | `70:10001` | 0440 | postgres, reports |
| `notifications_db_admin_password`, `notifications_db_password` | postgres | `70:70` | 0400 | postgres (relleno: ningún servicio los usa) |
| `redis_auth.conf` (`requirepass <valor>`) | `/run/secrets/redis_auth.conf` | `999:1000` | 0400 | redis |
| `redis_password` | redis: igual; identity: `REDIS_PASSWORD` | `999:10001` | 0440 | redis (healthcheck), identity |
| `rabbitmq_defaults.conf` (`default_user`/`default_pass`) | `/etc/rabbitmq/conf.d/90-scs-defaults.conf` | `100:101` | 0400 | rabbitmq |
| `rabbitmq_app_password` | judicial/reports: `RABBITMQ_PASSWORD` | `0:10001` | 0440 | judicial, reports |
| `jwt_private_key_pem` (PKCS#8, RSA ≥ 2048) | identity: `JWT_RSA_PRIVATE_KEY_PEM` | `10001:10001` | 0400 | identity |
| `bootstrap_admin_password` | bootstrap: `/run/bootstrap/admin_password` | `10001:10001` | 0400 | solo el comando de bootstrap |

Reglas verificadas de configtree (`SPRING_CONFIG_IMPORT=optional:configtree:/run/secrets/`): el nombre del
archivo debe coincidir **exactamente** (mayúsculas incluidas) con el marcador `${...}` del yml, o ser el
nombre de la propiedad (`spring.datasource.password`); un nombre estilo entorno sin marcador no se vincula.
Solo se recorta un único `\n` final en archivos de una línea.

### Creación (una sola vez, en una shell de root: `sudo -i`)

Ningún comando imprime valores. Los existentes no se sobrescriben (`[ -e ]`): cambiar una contraseña de base de
datos con el volumen ya inicializado no cambia el rol en PostgreSQL.

```bash
set -eu; umask 077
install -d -o root -g root -m 0700 /opt/scs/secrets && cd /opt/scs/secrets
gen() { [ -e "$1" ] || printf '%s' "$(openssl rand -hex 32)" > "$1"; }
for f in postgres_superuser_password identity_db_admin_password identity_db_password judicial_db_admin_password \
         judicial_db_password reports_db_admin_password reports_db_migrator_password reports_db_password \
         notifications_db_admin_password notifications_db_password redis_password rabbitmq_app_password; do gen "$f"; done
[ -e redis_auth.conf ] || printf 'requirepass %s\n' "$(cat redis_password)" > redis_auth.conf
RMQ_USER=$(sed -n 's/^SCS_RABBITMQ_USER=//p' /opt/scs/app/deploy/demo/demo.env)   # demo.env ya creado (sección 5)
[ -n "$RMQ_USER" ] && { [ -e rabbitmq_defaults.conf ] || \
  printf 'default_user = %s\ndefault_pass = %s\n' "$RMQ_USER" "$(cat rabbitmq_app_password)" > rabbitmq_defaults.conf; }
# Propietarios y modos según la tabla
chown 0:0 postgres_superuser_password;                                   chmod 0400 postgres_superuser_password
for f in identity_db_admin_password identity_db_password judicial_db_admin_password judicial_db_password \
         reports_db_migrator_password reports_db_password; do chown 70:10001 "$f"; chmod 0440 "$f"; done
for f in reports_db_admin_password notifications_db_admin_password notifications_db_password; do chown 70:70 "$f"; chmod 0400 "$f"; done
chown 999:1000 redis_auth.conf;         chmod 0400 redis_auth.conf
chown 999:10001 redis_password;         chmod 0440 redis_password
chown 100:101 rabbitmq_defaults.conf;   chmod 0400 rabbitmq_defaults.conf
chown 0:10001 rabbitmq_app_password;    chmod 0440 rabbitmq_app_password
stat -c '%a %u:%g %s %n' /opt/scs/secrets/*     # revisar contra la tabla; tamaño > 0
for f in /opt/scs/secrets/*_password; do [ "$(tail -c1 "$f" | od -An -c | tr -d ' ')" != '\n' ] || echo "SALTO FINAL: $f"; done
```

`jwt_private_key_pem` y `bootstrap_admin_password` se crean aparte (secciones 4.1 y 7).

### 4.1 Clave RS256 de JWT: generación, custodia, instalación y rotación

identity-service exige PKCS#8 (`-----BEGIN PRIVATE KEY-----`) y RSA de al menos 2048 bits (lo comprueba al
arrancar). Usa **una sola** clave activa, identificada por `SCS_JWT_KID`.

Generación (preferiblemente en una estación de administración, no en la VM):

```bash
umask 077
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out jwt_private_key_pem
head -1 jwt_private_key_pem                                     # -----BEGIN PRIVATE KEY-----
openssl pkey -in jwt_private_key_pem -noout -text | head -1     # Private-Key: (3072 bit, 2 primes)
openssl pkey -in jwt_private_key_pem -pubout | sha256sum        # huella de la pública: anotarla con el kid
```

Custodia externa: copia **cifrada** fuera de la VM (destino a decidir: `<CUSTODIA>`), nunca en el repositorio:

```bash
openssl pkcs8 -topk8 -v2 aes-256-cbc -in jwt_private_key_pem -out jwt_private_key_<kid>.p8.enc   # pide frase
openssl pkcs8 -in jwt_private_key_<kid>.p8.enc -nocrypt -topk8 | openssl pkey -pubout | sha256sum  # misma huella
```

Instalación en la VM (transferir por SSH, sin pasar por otros sistemas):

```bash
scp jwt_private_key_pem <usuario_vm>@<DOMINIO_O_IP>:/tmp/jwt.tmp
ssh <usuario_vm>@<DOMINIO_O_IP> 'sudo install -o 10001 -g 10001 -m 0400 /tmp/jwt.tmp /opt/scs/secrets/jwt_private_key_pem && shred -u /tmp/jwt.tmp'
shred -u jwt_private_key_pem      # en la estación, tras comprobar la copia cifrada
```

`SCS_JWT_KID` en `demo.env`: identificador nuevo por clave (p. ej. `scs-demo-<AAAAMMDD>`).

Rotación (programada o ante sospecha de compromiso):

1. Generar y custodiar una clave nueva como arriba, con un `kid` nuevo.
2. Instalarla en `/opt/scs/secrets/jwt_private_key_pem` (mismo propietario y modo) y cambiar `SCS_JWT_KID`.
3. `$C up -d identity-service`, después `$C restart api-gateway judicial-service reports-service` para que
   vuelvan a leer el JWKS.
4. Verificar: `$C exec api-gateway curl -fsS http://identity-service:8080/.well-known/jwks.json` muestra solo el
   `kid` nuevo.

Efecto: los access token firmados con la clave anterior dejan de validarse de inmediato (caducan en 15 min de
todos modos). Los refresh token son opacos (hash en la base de identity) y siguen sirviendo para obtener un
access token nuevo. Ante compromiso, invalidar además las sesiones según el procedimiento que se decida. La
copia cifrada de la clave anterior se conserva hasta que no quede ningún token que dependa de ella.

## 5. Variables no secretas (`demo.env`)

`/opt/scs/app/deploy/demo/demo.env` (`root:root 0640`; no contiene secretos):

`SCS_IMAGE_TAG`, `SCS_CADDY_IMAGE_TAG`, `SCS_SITE_ADDRESS` (dominio), `SCS_JWT_ISSUER` (p. ej.
`urn:scs:demo:identity`, igual en los cuatro servicios), `SCS_JWT_KID` (versionar al rotar la clave),
`SCS_RABBITMQ_USER`, `SCS_SECRETS_DIR` (por defecto `/opt/scs/secrets`), `SCS_PG_RESTART`,
`SCS_JUDICIAL_DISTRICT_CODE` (por defecto `DEMO`; hoy ningún servicio Java lo lee) y, solo para el
bootstrap, `SCS_BOOTSTRAP_ADMIN_*` (usuario, correo, nombres y apellidos del primer administrador: a decidir).

## 6. Procedimiento de arranque (cada paso con autorización)

Desde `/opt/scs/app/deploy/demo`:

```bash
C="sudo docker compose -f compose.demo.yaml --env-file demo.env"
# 1. Validación sin crear nada
$C config --quiet
# 2. Datos (primera inicialización con SCS_PG_RESTART=no)
$C up -d postgres redis rabbitmq
$C logs postgres | grep -E 'sourcing|running|SCS:|ERROR'      # debe verse "SCS: inicialización verificada"
$C ps postgres                                                 # healthy (exige la marca .scs-init-verified)
# Ningún *PASSWORD* en el entorno del servidor. Como usuario postgres (dueño del proceso 1): como root,
# /proc/1/environ da "Permission denied" y grep -c imprimiría 0 igualmente (falso negativo).
$C exec -u postgres postgres sh -c 'tr "\0" "\n" < /proc/1/environ | cut -d= -f1' > /tmp/pg_env_names \
  && echo "lectura OK: $(wc -l < /tmp/pg_env_names) variables, $(grep -c PASSWORD /tmp/pg_env_names) con PASSWORD"
rm -f /tmp/pg_env_names
# Válido solo si se imprime "lectura OK" con más de 0 variables y "0 con PASSWORD".
# 3. Si la inicialización falló (postgres unhealthy): NO borrar el volumen; ver Recuperación.
# 4. Init verificada (healthy): SCS_PG_RESTART=unless-stopped en demo.env y "$C up -d postgres"
# 5. Servicios
$C up -d
$C ps      # postgres, redis, rabbitmq, identity, judicial, reports, api-gateway y frontend: healthy.
           # caddy: "running" (su imagen no define healthcheck); se comprueba con HTTPS (sección 8).
```

## 7. Primer administrador (bootstrap)

```bash
# Contraseña elegida por el responsable (8-128 caracteres, una línea), sin eco ni historial:
sudo bash -c 'umask 077; IFS= read -rsp "Contraseña: " P && printf "%s" "$P" > /opt/scs/secrets/bootstrap_admin_password'
sudo chown 10001:10001 /opt/scs/secrets/bootstrap_admin_password && sudo chmod 0400 /opt/scs/secrets/bootstrap_admin_password
# SCS_BOOTSTRAP_ADMIN_USERNAME/CORREO/NOMBRES/APELLIDOS en demo.env
$C --profile bootstrap run --rm identity-bootstrap; echo "exit=$?"   # 0 = creado, 2 = ya existía; 3 = archivo rechazado
sudo shred -u /opt/scs/secrets/bootstrap_admin_password              # retirar tras el exit 0/2
```

El comando rechaza el archivo si el grupo puede escribirlo o si otros pueden acceder (admite 0400/0440/0600/0640).

## 8. HTTPS con Caddy y ACME

Caddy obtiene el certificado de `<DOMINIO>` automáticamente (HTTP-01/TLS-ALPN-01) al arrancar; requiere el DNS
de la sección 2 y 80/443 abiertos desde Internet. No hay correo ACME configurado (opcional; añadirlo sería un
cambio del `Caddyfile`). Certificados y cuenta ACME se guardan en el volumen `scs-demo_caddy_data`; la
renovación es automática dentro del propio Caddy (con antelación al vencimiento) mientras el contenedor esté en
marcha. `admin off`: no hay recarga en caliente; un cambio de configuración exige `$C up -d caddy`.

```bash
$C logs caddy | grep -iE 'certificate obtained|obtain|error'
curl -sSI https://<DOMINIO>/ | head -1                                       # HTTP/2 200
curl -sSI http://<DOMINIO>/ | grep -iE '^HTTP|^location'                     # 308 -> https://
echo | openssl s_client -connect <DOMINIO>:443 -servername <DOMINIO> 2>/dev/null | openssl x509 -noout -issuer -subject -dates
```

No borrar `scs-demo_caddy_data`: perder la cuenta y los certificados obliga a reemitir y puede chocar con los
límites de emisión de la CA. Si la emisión falla, revisar DNS, NSG y hora antes de reintentar.

## 9. Comprobaciones posteriores al despliegue

| Comprobación | Comando | Esperado |
|---|---|---|
| Puertos (VM) | `sudo ss -tlnp` | Escuchan solo sshd (22) y docker-proxy (80, 443) |
| Puertos (externo) | desde fuera: `nc -zvw3 <DOMINIO> 5432 6379 5672 8080 15672` | Todos cerrados/filtrados |
| Estado | `$C ps` | 8 healthy + caddy running; sin reinicios en bucle |
| TLS | ver sección 8 | Certificado válido para `<DOMINIO>` |
| Actuator/JWKS | `curl -s -o /dev/null -w '%{http_code}' https://<DOMINIO>/actuator/health` (y `/.well-known/jwks.json`) | 404 |
| JWKS interno | `$C exec api-gateway curl -fsS http://identity-service:8080/.well-known/jwks.json` | JSON con `SCS_JWT_KID` |
| Prefijo | `curl -s -o /dev/null -w '%{http_code}' -X POST https://<DOMINIO>/api/v1/auth/login` | 400/401 de la API, no la SPA |
| Secretos | `sudo docker inspect` de todos los contenedores; `$C exec identity-service ls -ln /run/secrets` | Sin valores; propietarios según la tabla |
| UIDs | `$C exec <svc> id -u` | backends 10001, frontend 101, caddy 10002 |
| DLX | `$C exec rabbitmq rabbitmqctl list_exchanges name type \| grep dlx` | `direct`; sin 406 en logs |
| Eventos → reports | Crear un expediente sintético en la UI; `GET /api/v1/reports/expedientes/<id>/timeline` y `/resumen` con un usuario judicial | 200 con la versión 1; `$C exec rabbitmq rabbitmqctl list_queues name messages \| grep dlq` → 0 |
| IP original (T1/T2) | Login fallido desde dos IP y con `-H 'X-Real-IP: 203.0.113.7' -H 'X-Forwarded-For: 203.0.113.8'` | Auditoría con las IP reales, nunca 203.0.113.x |
| Límite (T4) | 11 logins en 1 min desde A; 1 desde B | A: 429 con `Retry-After`; B: no afectado |
| Aviso | Abrir `https://<DOMINIO>/` | Se ve el aviso de demostración académica |
| CSP | Recorrido completo en el navegador | 0 violaciones; luego pasar a `Content-Security-Policy` |
| Memoria | `sudo docker stats --no-stream` durante 24 h | Sin OOM; > 20 % libre |

Desbloqueo manual de una cuenta (autorizado y anotado): esperar el TTL o
`$C exec redis sh -c 'REDISCLI_AUTH="$(cat /run/secrets/redis_password)" redis-cli DEL auth:blocked:<id> auth:attempts:<id>'`
para el usuario y el correo en minúsculas.

## 10. Copias de seguridad

Destino local `/opt/scs/backups` (`root:root 0700`) y copia diaria fuera de la VM a `<DESTINO_BACKUP>` (a
decidir). Los volcados contienen datos y hashes de contraseñas: tratarlos como secretos.

```bash
sudo install -d -o root -g root -m 0700 /opt/scs/backups
D=/opt/scs/backups/$(date -u +%Y%m%dT%H%MZ); sudo install -d -m 0700 "$D"
# PostgreSQL (en caliente, consistente por base)
$C exec -T -u postgres postgres pg_dumpall --globals-only | sudo tee "$D/globals.sql" >/dev/null
for db in identity_db judicial_db reports_db notifications_db; do
  $C exec -T -u postgres postgres pg_dump -Fc -d "$db" | sudo tee "$D/$db.dump" >/dev/null; done
# RabbitMQ: solo definiciones (no mensajes)
$C exec -T rabbitmq rabbitmqctl export_definitions - | sudo tee "$D/rabbitmq-definitions.json" >/dev/null
# caddy_data (cuenta ACME y certificados) con la imagen de postgres ya presente, sin red
PGIMG=$(sudo docker inspect --format '{{.Config.Image}}' "$($C ps -q postgres)")
sudo docker run --rm --network none --user 0 -v scs-demo_caddy_data:/src:ro -v "$D":/backup \
  --entrypoint tar "$PGIMG" -C /src -czf /backup/caddy_data.tar.gz .
# Secretos (incluye la clave JWT) cifrados con frase
sudo tar -C /opt/scs -czf - secrets | sudo openssl enc -aes-256-cbc -pbkdf2 -iter 600000 -salt -out "$D/secrets.tar.gz.enc"
sudo sh -c "cd '$D' && sha256sum * > SHA256SUMS && chmod 0400 *"
sudo cat "$D/judicial_db.dump" | $C exec -T -u postgres postgres pg_restore --list | head -3   # el volcado se puede leer
```

La copia de la clave JWT también existe en la custodia externa cifrada (sección 4.1).

## 11. Restauración y recuperación (sin eliminar volúmenes existentes)

Prohibido como recuperación: `down -v`, `docker volume rm`, `docker volume prune`, `docker system prune`. Antes
de cualquier restauración: copia de seguridad del estado actual (sección 10) y autorización.

1. **Diagnóstico**: `$C logs --tail=200 <svc>`, `sudo docker volume inspect scs-demo_pgdata`.
2. **PGDATA incompleto** (postgres unhealthy sin la marca, backends sin arrancar), sin borrar ni sobrescribir el
   volumen: `$C exec -u postgres postgres bash /opt/scs/scs-init-recovery.sh reparar`.
   Reaplica `01-init-databases.sql` (idempotente) y ejecuta las verificaciones de `99`; solo crea la marca si
   todas pasan (salida 0). Se niega si la marca ya existe (salida 2). Salida 1 = sigue incompleto: revisar el
   mensaje y no continuar; usar el punto 4.
3. **Restaurar una base en la misma instancia** (roles intactos), con los servicios que la usan detenidos:
   ```bash
   D=/opt/scs/backups/<copia>                      # directorio de la copia a restaurar
   sudo sh -c "cd '$D' && sha256sum -c SHA256SUMS"
   $C stop api-gateway identity-service judicial-service reports-service
   sudo cat "$D/judicial_db.dump" | $C exec -T -u postgres postgres pg_restore --clean --if-exists --single-transaction -d judicial_db
   $C up -d && $C ps
   ```
4. **Recreación aislada** (pérdida o corrupción del volumen): otro proyecto (`-p scs-restore`) con un volumen
   **nuevo** y sin puertos publicados (override con `ports: !reset []` en caddy), los mismos secretos y el mismo
   commit. Tras su init verificada, restaurar cada base con `pg_restore --clean --if-exists --single-transaction`,
   validar (sección 9, accediendo desde la red del proyecto) y cambiar la referencia con autorización. El
   volumen anterior se conserva hasta autorizar su borrado.
5. **caddy_data**: con caddy detenido (`$C stop caddy`), extraer en un volumen nuevo o, con autorización, en el
   existente:
   `sudo docker run --rm --network none --user 0 -v scs-demo_caddy_data:/dst -v "$D":/backup:ro --entrypoint tar "$PGIMG" -C /dst -xzf /backup/caddy_data.tar.gz`
   y `$C up -d caddy`.
6. **Secretos / clave JWT**: `sudo openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -in "$D/secrets.tar.gz.enc" | sudo tar -C /opt/scs -xzpf -`
   (conserva propietarios y modos); o reinstalar la clave desde la custodia (sección 4.1).

**Transición de volúmenes verificados antes de la marca.** Un volumen inicializado con una versión anterior
no tiene `.scs-init-verified` y, con el healthcheck nuevo, postgres queda unhealthy aunque esté bien. No se
presupone: tras el respaldo, ejecutar `$C exec -u postgres postgres bash /opt/scs/scs-init-recovery.sh verificar`,
que solo comprueba (no cambia roles, bases ni privilegios) y crea la marca únicamente si todas las
verificaciones pasan. Si falla (salida 1), tratarlo como PGDATA incompleto (punto 2).

**Códigos de `scs-init-recovery.sh`** (los dos modos se ejecutan solo sobre un PGDATA **sin** la marca):

| Situación | `verificar` | `reparar` |
|---|---|---|
| Marca `.scs-init-verified` presente | 2, sin ejecutar ninguna comprobación ni tocar la marca | 2, sin ejecutar 00/01/99 |
| Sin marca, todas las verificaciones pasan | 0, crea la marca (sin cambiar la base) | 0, reaplica 01 y crea la marca |
| Sin marca, alguna verificación falla | 1, no crea la marca; lista los fallos | 1, no crea la marca; lista los fallos |
| No se ejecuta como `postgres` o modo desconocido | 2 | 2 |
| Servidor sin responder en el socket local | 1 | 1 |

Con la marca presente, el código 2 es el resultado esperado y no indica un problema: el healthcheck ya da
el PGDATA por verificado. Ninguno de los dos modos sirve para "volver a comprobar" un volumen sano; para
eso, consultar el estado del servicio (`$C ps postgres`) y las comprobaciones de la sección 9.

## Scripts de init de PostgreSQL

`docker/postgres/00-load-secrets.sh` y `99-verify-and-clear.sh`: `root:root 0444`, **sin** bit de ejecución.
`00` exporta las nueve contraseñas para `01-init-databases.sql` (si falta una, el SQL lanza un error explícito
y `psql` termina con código 3); `99` las elimina antes de `exec postgres`, comprueba roles, bases, que PUBLIC no
tenga CONNECT, que ningún rol de servicio sea SUPERUSER/CREATEDB y el propietario y los privilegios del esquema
`reports`, y **solo si todo es correcto** crea la marca `/var/lib/postgresql/data/.scs-init-verified`. El
healthcheck exige la marca y `pg_isready`, y los backends esperan a `service_healthy`: un PGDATA a medias
(init interrumpida) nunca se da por bueno al reiniciar.

Docker Desktop para Windows presenta los archivos montados desde el disco de Windows como `777 root`; con eso
el entrypoint *ejecuta* `00` (que aborta, a propósito) y el bootstrap rechaza su archivo. Las pruebas locales en
Windows deben montar copias con los modos de la tabla; en la VM rigen los modos reales del host.

## Pruebas automatizadas locales

```bash
docker/postgres/tests/run-init-tests.sh     # imagen exacta de Compose; init, secreto ausente, 00/99 ejecutables,
                                            # SQL sin variables (código 3), PUBLIC/roles/esquema, PGDATA a medias
                                            # persistente, reparación y transición (volúmenes propios, se eliminan)
deploy/demo/tests/check-compose.sh          # puertos, redes e ip_range, secretos, entorno, límites, digests, healthcheck
deploy/demo/tests/run-network-tests.sh      # IP fijas frente a dinámicas con y sin ip_range (redes propias, se eliminan)
deploy/demo/tests/run-caddy-tests.sh        # módulo fijado, límite por IP, X-Real-IP, bloqueo, cabeceras, UID
(cd services/api-gateway && ./mvnw -B test)  # incluye RealIpHeaderTrustGlobalFilterTest y X-Real-IP por par
(cd services/identity-service && ./mvnw -B test -Dtest=RemoteIpValveComposeConfigIntegrationTest)
(cd services/reports-service && ./mvnw -B test)  # incluye JudicialProducerHeadersAmqpIntegrationTest (__TypeId__ de judicial)
```
