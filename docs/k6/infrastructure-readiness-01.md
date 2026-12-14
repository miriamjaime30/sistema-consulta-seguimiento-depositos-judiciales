# TASK-64J-INFRASTRUCTURE-READINESS-01 — Plan de Infraestructura Desechable para k6

**Fecha:** 2026-12-01  
**Repositorio:** `TASK-62K-rewrite`  
**Rama:** `task-62e-sanitized`  
**HEAD:** `012ecdddd623f2a511e5c7eebaae3a0862833028`  
**Estado de autorización para `TASK-64K`:** **`NO APTO` (bloqueado por infraestructura externa y allowlists vacías)**

> Este documento consolida el plan técnico verificable de infraestructura desechable reutilizando la base ya aprobada hasta `REMEDIATION-09` (`performance/k6/launcher.py`, `lifecycle.py`, `lifecycle_manager.py`, `manifest_store.py`, `lib/beneficiary-api.js`, `seeder.py` y `remediation-04`/`remediation-08`/`remediation-09`). Redactar este plan **no** habilita el runtime ni sustituye la evidencia de ejecución en infraestructura real.

---

## 1. Arquitectura propuesta

La arquitectura separa físicamente o por virtualización el entorno de pruebas k6 respecto al equipo de desarrollo habitual:

```text
[Equipo de desarrollo habitual]
   (sin acceso a socket/certificados/almacenamiento del daemon desechable)
                |
                | (acceso exclusivo de operador autorizado)
                v
[VM / Host Linux dedicado y desechable]
  ├── Cuenta operativa dedicada: scs-k6-op (sin sudo sin restricción ni acceso al daemon habitual)
  ├── Almacenamiento Docker dedicado (/var/lib/docker en volumen/disco efímero propio)
  ├── Docker Daemon desechable (Engine + Compose v2 con versiones fijadas, socket 0600 o mTLS)
  ├── Runner Python/Node (launcher.py + lifecycle.py + seeder.py)
  └── Stack k6 aislado (compose.k6.yaml):
        ├── clients_internal (bridge, internal: true): k6-driver <-> api-gateway:8080
        └── services_internal (bridge, internal: true): api-gateway <-> identity/judicial/reports <-> postgres/redis/rabbitmq
```

- **Aislamiento de cómputo y almacenamiento:** Toda corrida se ejecuta en una VM o host dedicado con disco propio para `/var/lib/docker`. No comparte socket, daemon, volúmenes ni redes con el entorno habitual.
- **Control del ciclo de vida y secretos:** Únicamente `launcher.py` (`validate`, `up`, `verify`, `status`, `run-driver`, `recover`, `down`) gestiona el stack, cargando `K6_TOKEN` por `--token-stdin` hacia `K6_TOKEN_FILE=/run/secrets/k6_token` (`:ro`) con ACLs verificadas.
- **Aislamiento de red:** `compose.k6.yaml` prohíbe `ports:` publicados hacia el host y encierra los contenedores en `clients_internal` y `services_internal` (`internal: true`).

---

## 2. Modelo de amenazas y límites de confianza

### 2.1. Controles preventivos vs. detectivos

| Tipo | Control | Qué mitiga | Límite de confianza |
|---|---|---|---|
| **Preventivo (Infraestructura)** | VM/host dedicado + almacenamiento separado + cuenta `scs-k6-op` dueña exclusiva del socket `0600` o certs mTLS | Impide en la práctica que el usuario habitual ejecute `docker run`, `docker compose run` o monte volúmenes persistentes habituales | Requiere aprovisionamiento real y administración OS/VM fuera del repositorio |
| **Preventivo (Código/Política)** | `launcher-policy.json` *fail-closed*, `DIGEST_RE`, `K6_TOKEN_FILE` (`:ro`), limpieza de `K6_TOKEN` y `DOCKER_*` en `launcher.py`, redes `internal: true`, usuario `10001:10001` en `Dockerfile.backend` | Impide tags mutables, fuga de `K6_TOKEN` en `Config.Env`/`argv`, publicación de puertos y deriva de `compose.k6.yaml` | **Un wrapper Python y un `docker context` NO son barrera** frente a un usuario que ya posea acceso directo al socket del daemon |
| **Detectivo (Código/Runtime)** | Verificación pre/post de `Daemon ID` y fingerprint de endpoint, SHA-256 de `compose.k6.yaml`, `RepoDigests`, `k6_run_identity` en `identity_db`, inspección de rutas/egreso/DNS canary | Detecta cambio de daemon/contexto/archivo Compose, sustitución de imágenes, colisión de base de datos o fuga de red (`GHSA-mq39-4gv4-mvpx`) | Detecta anomalías durante o después de la operación; no sustituye al aislamiento OS/VM |

> **Regla explícita:** Un `docker context` distinto apuntando al mismo daemon o socket del entorno habitual **no constituye aislamiento** ni barrera de seguridad.

---

## 3. Requisitos del host

1. **Sistema operativo y capacidades:** VM o host Linux dedicado (recomendado frente a Windows Desktop para contar con aislamiento nativo de `dockerd`, permisos POSIX `0600`/`0700` y soporte completo de creación de symlinks para ejecutar las 3 pruebas actualmente omitidas en Windows).
2. **Integridad, versiones fijadas y ciclo de vida de Docker Engine y Compose (`PENDIENTE` de instalación real):**
   - **Origen e integridad de paquetes:** instalar Docker Engine (`docker-ce`, `containerd.io`) y Compose (`docker-compose-plugin`) exclusivamente desde los repositorios oficiales firmados de la distribución, verificando las llaves y firmas GPG (`apt` / `dnf`) antes de instalar. Queda **prohibido** instalar paquetes desde repositorios no verificados o binarios sin firma.
   - **Registro obligatorio por campaña:** documentar en el acta de cada campaña las salidas exactas de `docker version` y `docker compose version`, junto con la versión del sistema operativo, kernel (`uname -r`), arquitectura (`uname -m`) y versiones de paquetes instalados (`dpkg -l` / `rpm -qa`).
   - **Política de reconstrucción y seguridad continua:** fijar versiones **no equivale a mantenerlas seguras**. Ante nuevos CVEs relevantes (Engine, `containerd`, `runc`, Compose), vulnerabilidades críticas o cambios de versión, se debe **reconstruir la VM desde una imagen base limpia** en lugar de parchar *in-place* una VM ya utilizada.
   - **Revalidación previa por campaña:** antes de cada campaña, revalidar `GHSA-mq39-4gv4-mvpx` y los avisos de seguridad aplicables a la versión fijada (complementado con la prueba canary DNS en runtime).
3. **Almacenamiento independiente:** Volumen/partición efímera dedicada para `/var/lib/docker` (sin acceso ni montajes hacia volúmenes del entorno habitual).
4. **Restricciones de red del host:** Firewall de host/VM restringido (sin exposición de puertos del stack; egreso limitado únicamente a la ventana controlada de descarga de imágenes aprobadas por digest, y bloqueado o auditado durante la ejecución de pruebas).

---

## 4. Controles de acceso al daemon

> Ambas opciones son especificaciones de diseño pendientes de aprovisionamiento (`PENDIENTE`); ninguna se encuentra desplegada actualmente.

- **Cuenta operativa dedicada (`scs-k6-op`):**
  - Cuenta sin privilegios `root` ni `sudo` irrestricto; sin pertenencia al grupo `docker` del daemon habitual.
  - La cuenta habitual del desarrollador **no** pertenece al grupo propietario del socket ni posee acceso de lectura a los certificados mTLS ni al directorio `/var/lib/docker` desechable.
- **Mecanismo de acceso al daemon (elegir e implementar uno en la VM):**
  - **Opción A (Socket Unix local con unidad `systemd` en la VM):**
    - Configurar una unidad `systemd` dedicada (`docker-k6.socket`) con `SocketUser=scs-k6-op`, `SocketGroup=scs-k6-op`, `SocketMode=0600` y directorio de runtime dedicado (`/run/docker-k6`) con permisos `0700` propiedad de `scs-k6-op:scs-k6-op`.
    - Verificar propiedad y permisos efectivos mediante `stat` / `ls -ld` / `systemctl cat docker-k6.socket` y confirmar mediante prueba negativa que usuarios no autorizados no pertenecen al grupo Docker ni pueden acceder al socket.
    - **Cierre y destrucción del socket:** al finalizar la campaña, detener y deshabilitar `docker-k6.socket` y `docker-k6.service`, eliminar el archivo del socket y el directorio `/run/docker-k6` y destruir la VM.
  - **Opción B (Endpoint TCP+mTLS sin exposición pública):**
    - `dockerd` con `--tlsverify`, `--tlscacert`, `--tlscert`, `--tlskey`, vinculado únicamente a interfaz privada/loopback sin exposición pública y restringido por firewall a la IP de control autorizada.
    - **CA efímera y vida corta:** generar una CA efímera exclusiva por VM/campaña y emitir certificados servidor/cliente de corta duración acotados a la campaña.
    - **Identidad y claves:** exigir validación estricta de cadena de confianza y CN/SAN en servidor y cliente; proteger las claves privadas con permisos `0600` dentro de un directorio `0700` exclusivo de `scs-k6-op` en el `docker context` aprobado (compatible con la limpieza de `DOCKER_CONTEXT`, `DOCKER_HOST`, `DOCKER_TLS_VERIFY` y `DOCKER_CERT_PATH` en `launcher.py:468-470, 661-665`).
    - **Revocación y destrucción:** invalidar/revocar los certificados al finalizar la campaña y destruir por completo la CA, claves privadas y certificados junto con la destrucción de la VM.
- **Imposibilidad práctica de bypass por usuario habitual:** Sin credenciales SSH/OS de `scs-k6-op`, sin acceso al socket `0600` ni a los certificados mTLS, el usuario habitual no puede ejecutar `docker run` ni `docker compose run` contra el daemon desechable.

---

## 5. Inventario de imágenes y digests

### 5.1. Imágenes declaradas en `compose.k6.yaml` (8 imágenes)

Todas permanecen **`PENDIENTE`** en `performance/k6/launcher-policy.json` (no se inventan versiones ni digests).

| # | Servicio (`compose.k6.yaml`) | Imagen / Versión declarada | Arq. destino | `RepoDigest` | Procedencia y método de obtención | Clave en `launcher-policy.json` | Evidencia a conservar |
|---|---|---|---|---|---|---|---|
| 1 | `postgres` | `postgres:16-alpine` | `amd64` (o arq. del host desechable) | `PENDIENTE` | Pull controlado en daemon desechable; `docker image inspect --format '{{json .RepoDigests}}'` | `approved_infrastructure_images.postgres.digest_reference` | Salida `docker image inspect`, fecha, operador, versión Engine |
| 2 | `redis` | `redis:7-alpine` | Igual al host | `PENDIENTE` | Igual al anterior | `approved_infrastructure_images.redis.digest_reference` | Igual al anterior |
| 3 | `rabbitmq` | `rabbitmq:3-management-alpine` | Igual al host | `PENDIENTE` | Igual al anterior | `approved_infrastructure_images.rabbitmq.digest_reference` | Igual al anterior |
| 4 | `identity-service` | Local (`Dockerfile.backend`, base `eclipse-temurin:21-jre-jammy`) | Igual al host | `PENDIENTE` | Compilar JAR desde commit aprobado -> `docker build` -> `docker push` a registry controlado -> `docker pull @sha256:...` en daemon desechable | `approved_application_images.identity-service` | Commit Git, SHA-256 del JAR, tag inmutable, `RepoDigest` tras pull |
| 5 | `judicial-service` | Local (`Dockerfile.backend`, base `eclipse-temurin:21-jre-jammy`) | Igual al host | `PENDIENTE` | Igual al anterior | `approved_application_images.judicial-service` | Igual al anterior |
| 6 | `reports-service` | Local (`Dockerfile.backend`, base `eclipse-temurin:21-jre-jammy`) | Igual al host | `PENDIENTE` | Igual al anterior | `approved_application_images.reports-service` | Igual al anterior |
| 7 | `api-gateway` | Local (`Dockerfile.backend`, base `eclipse-temurin:21-jre-jammy`) | Igual al host | `PENDIENTE` | Igual al anterior | `approved_application_images.api-gateway` | Igual al anterior |
| 8 | `k6-driver` | `grafana/k6` (fijar versión exacta inmutable antes del pull; sin `latest`) | Igual al host | `PENDIENTE` | Fijar versión en acta -> pull en daemon desechable -> `docker image inspect` | `approved_driver_images[0]` | Versión exacta fijada, `RepoDigest` exacto |

### 5.2. Imágenes auxiliares requeridas por el procedimiento de validación de red

- Para ejecutar las pruebas de aislamiento de red, rutas (`ip route` / `ip -6 route`), conectividad interna y DNS canary descritas en `remediation-04-disposable-environment-readiness.md` §5 sin instalar herramientas en runtime, se requiere una **imagen auxiliar de sonda de red** fijada por versión y `@sha256:<64 hex>` durante la fase de validación de infraestructura (fuera de `compose.k6.yaml`).
- `performance/k6/launcher-policy.json` **no** define una clave para sonda de red (ni se inventa aquí); su uso queda acotado a la verificación previa de red de la VM desechable, registrando su `RepoDigest` y comando exacto en la bitácora de infraestructura antes de destruir el contenedor sonda.

---

## 6. Matriz de evidencias

| Requisito | Evidencia | Método de verificación | Resultado actual | Bloqueo |
|---|---|---|---|---|
| **Aislamiento del daemon** | VM/host separado, cuenta `scs-k6-op`, rechazo al usuario habitual al intentar `docker info` | Prueba negativa desde cuenta habitual + `ls -l` socket / mTLS | **SIN EVIDENCIA** | Aprovisionamiento externo de VM/host |
| **Identidad del daemon** | `Daemon ID` y endpoint fingerprint distintos al daemon habitual | `docker --context <desechable> info --format '{{.ID}}'` vs `<habitual>` | **SIN EVIDENCIA** | Daemon desechable inexistente |
| **Almacenamiento independiente** | `Docker Root Dir` en disco dedicado e inventario vacío inicial (`ps -a`, `volume ls`) | `docker info --format '{{.DockerRootDir}}'` + `df -h` | **SIN EVIDENCIA** | Daemon desechable inexistente |
| **Imágenes verificadas por digest** | 8 `RepoDigests` reales (`@sha256:...`) + SHA-256 de JARs + versión fija de `grafana/k6` | `docker image inspect --format '{{json .RepoDigests}}'` | **SIN EVIDENCIA** | Sin builds/pulls realizados |
| **Allowlists completas y aprobadas** | `performance/k6/launcher-policy.json` con todas las claves reales pobladas y revisadas | `launcher.py validate` con exit code `0` | **PENDIENTE (vacío)** | Depende de digests y daemon ID reales |
| **Hash de `compose.k6.yaml`** | SHA-256 `FFCC695791AA337C6597CE0D07F8DEA55B6E90730287708EC200A0480F1E1AE8` | `sha256sum compose.k6.yaml` == `policy.compose_sha256` | **VERIFICADO (offline)** | Ninguno |
| **Secretos protegidos** | `K6_TOKEN_FILE` obligatorio (`beneficiary-api.js`), `--token-stdin` (`launcher.py`), ACLs verificables (`lifecycle.py`) | `node --test` (`5/5`) + `unittest` (`74/77` ok, `3` skipped Windows) + inspección `docker inspect` en runtime | **PARCIAL (offline OK; runtime `PENDIENTE`)** | Falta validación en contenedor real y rama POSIX |
| **Red y DNS comprobados** | `internal: true`, sin `default via`, sin `host.docker.internal`, rechazo IPv4/IPv6 externo y DNS canary negativo | Pruebas §5 de `remediation-04` en la VM desechable | **SIN EVIDENCIA** | Requiere runtime en daemon desechable |
| **Limpieza probada** | Evidencia de `launcher.py down` + eliminación/reinicio de VM/disco + ausencia de contenedores/volúmenes | `docker ps -a`, `docker volume ls`, destrucción de VM/disco | **SIN EVIDENCIA** | Requiere entorno desechable activo |
| **Pruebas filesystem symlinks/junctions** | Las 3 pruebas omitidas en Windows ejecutadas sin omitir en runner capaz | `unittest` en Linux (symlinks) / Windows privilegiado (junction) | **PENDIENTE (3 omitidas en Windows)** | Runner con privilegio de symlinks |

---

## 7. Procedimiento de preparación y destrucción

### 7.1. Preparación controlada (orden estricto)
1. **Aprovisionar VM/host desechable** con disco Docker dedicado, versiones fijadas de Engine/Compose, cuenta `scs-k6-op` y socket `0600` (o mTLS).
2. **Verificar aislamiento negativo:** comprobar desde la cuenta de desarrollo habitual que no puede acceder al socket, certs mTLS ni directorio `/var/lib/docker` desechable.
3. **Ejecutar pruebas offline en el runner objetivo:** correr `node --test performance/k6/test_beneficiary_api.mjs` y `python -B -m unittest performance.k6.test_launcher performance.k6.test_seeder -v` verificando que en Linux las pruebas de symlink pasen sin omitirse (y validar la rama POSIX de `_write_protected_secret_file`).
4. **Construir y acreditar imágenes:** compilar los 4 servicios Java desde el commit aprobado, publicar en registry controlado, fijar versión inmutable de `grafana/k6` y hacer `pull` por digest en el daemon desechable de las 8 imágenes (y la sonda de red si aplica).
5. **Poblar y revisar `launcher-policy.json`:** registrar `approved_docker_contexts`, `approved_daemon_ids`, `approved_infrastructure_images`, `approved_application_images` y `approved_driver_images`; ejecutar `python -m performance.k6.launcher validate`.
6. **Validar red y DNS:** ejecutar las comprobaciones de `internal: true`, rutas IPv4/IPv6, `host.docker.internal`, egreso negativo y DNS canary antes de autorizar `TASK-64K`.

### 7.2. Destrucción completa (post-corrida)
1. Ejecutar `python -m performance.k6.launcher down --project <id> --confirm-down <id>`.
2. Respaldar fuera de la VM únicamente métricas agregadas/sanitizadas (nunca tokens, `.env`, dumps de BD ni secretos).
3. Eliminar volúmenes efímeros (`docker volume rm` / `docker system prune -af --volumes` dentro de la VM desechable).
4. **Destruir o revertir a snapshot limpio** la VM y su disco de almacenamiento Docker, revocar credenciales/tokens efímeros de la corrida y verificar que no queden contenedores, volúmenes ni archivos temporales de `scs-k6-*`.

---

## 8. Riesgos y dependencias externas

- **Dependencias externas:** provisión de VM/host dedicado, registry controlado para obtener `RepoDigests` de imágenes de aplicación, y credenciales efímeras de prueba.
- **Riesgos técnicos:**
  - *Fuga DNS en versiones vulnerables de Engine (`GHSA-mq39-4gv4-mvpx`):* mitigado exigiendo versión fijada no afectada + prueba canary DNS.
  - *Rama POSIX de `lifecycle.py` y pruebas de symlink:* aún no ejecutadas en Linux (actualmente probadas en Windows con `3` omisiones de symlinks/junctions).
  - *Error humano al compartir contexto o socket:* mitigado exigiendo VM/host separado y prueba negativa desde cuenta habitual.

---

## 9. Criterios de autorización de `TASK-64K`

Para cambiar el estado a **`APTO`** y autorizar `TASK-64K`, **todos** los siguientes criterios deben cumplirse con evidencia adjunta y responsable asignado (cualquier criterio crítico sin evidencia mantiene el estado **`NO APTO`**):

1. Aislamiento del daemon demostrado (VM/host dedicado + rechazo de acceso desde cuenta habitual).
2. Identidad del daemon verificada (`Daemon ID` y endpoint distintos al habitual).
3. Almacenamiento independiente demostrado (`Docker Root Dir` en disco efímero propio e inventario inicial vacío).
4. Las 8 imágenes de `compose.k6.yaml` verificadas por `RepoDigest` `@sha256:<64 hex>`.
5. `performance/k6/launcher-policy.json` completo y validado (`launcher.py validate` = `0`).
6. SHA-256 de `compose.k6.yaml` verificado contra `policy.compose_sha256`.
7. Secretos protegidos (`K6_TOKEN_FILE`, `--token-stdin`, ACLs verificadas y ausencia de token en `docker inspect` / `Config.Env`).
8. Red y DNS comprobados (`internal: true`, sin salida IPv4/IPv6, sin `host.docker.internal`, DNS canary negativo).
9. Procedimiento de limpieza y destrucción probado en seco sobre la VM desechable.
10. Evidencias firmadas/registradas con responsables identificados (Infraestructura/Operador, Seguridad y Responsable de prueba).

---

## 10. Dictamen de readiness actual

**`NO APTO` para ejecutar `TASK-64K`**

Aunque la preparación offline de código y pruebas (`REMEDIATION-01` a `REMEDIATION-09`) está completa y aprobada, **9 de los 10 criterios de infraestructura/runtime carecen aún de evidencia de ejecución** (incluyendo daemon desechable, almacenamiento separado, `RepoDigests` reales, allowlists en `launcher-policy.json`, pruebas de red/DNS y pruebas de symlinks en runner capaz). No debe iniciarse `TASK-64K` hasta completar la Sección 7.1 y satisfacer todos los criterios de la Sección 9.
