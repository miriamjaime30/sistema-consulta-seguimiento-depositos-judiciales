# Guía de Infraestructura Local con Docker Compose

**Proyecto:** Sistema Web de Consulta y Seguimiento de Depósitos Judiciales\
**Corte Superior de Justicia de Ayacucho**\
**Documento:** `docs/infraestructura-local.md`\
**Estado:** Operativo y Validado

---

## 1. Visión General

Este entorno provee la infraestructura compartida necesaria para la ejecución, prueba y desarrollo de los microservicios del sistema:

| Servicio | Imagen | Puerto Host (Loopback) | Propósito Principal |
| :--- | :--- | :--- | :--- |
| **PostgreSQL** | `postgres:16-alpine` | `127.0.0.1:5432` | Base de datos relacional con aislamiento lógico por microservicio |
| **Redis** | `redis:7-alpine` | `127.0.0.1:6379` | Protección contra fuerza bruta (bloqueo de IP/cuentas) y caché |
| **RabbitMQ** | `rabbitmq:3-management-alpine` | `127.0.0.1:5672` (AMQP)<br>`127.0.0.1:15672` (HTTP) | Broker de eventos asíncronos y Outbox Pattern; consola web |

---

## 2. Decisiones Arquitectónicas y Topología

### 2.1 Topología de PostgreSQL en Desarrollo vs. Producción
- **Desarrollo Local:** Se utiliza una **única instancia de contenedor PostgreSQL 16**, configurada con **4 bases de datos lógicamente independientes** (`identity_db`, `judicial_db`, `reports_db`, `notifications_db`).
  - **Justificación:** Reduce el consumo de memoria RAM y CPU en estaciones de desarrollo (~50 MB vs >250 MB de 4 contenedores separados) manteniendo estrictamente el aislamiento de datos (Data Sovereignty) exigido por la arquitectura de microservicios.
  - **Sin Acoplamiento Físico:** No existen `FOREIGN KEY` entre bases de datos ni consultas cruzadas.
  - **Transición a Producción:** Cada microservicio consume su base de datos a través de variables de entorno (`SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`). En producción, cada servicio puede apuntar a una instancia física o gestionada independiente (Cloud SQL, RDS, etc.) sin cambiar una sola línea de código.

### 2.2 Separación de Roles y Endurecimiento de Seguridad (Least Privilege)
Siguiendo el principio de mínimo privilegio y defensa en profundidad:
- **Admin / Migraciones (Flyway):** Rol propietario de la base de datos con permisos `CREATE` en el esquema para ejecutar migraciones DDL (`identity_admin`, etc.). Posee `NOCREATEDB` y no es superusuario.
- **Aplicación en Tiempo de Ejecución:** Rol restringido con permisos exclusivos de DML (`SELECT`, `INSERT`, `UPDATE`, `DELETE`) en tablas y `USAGE, SELECT` en secuencias (`identity_app`, etc.). Posee `NOCREATEDB` y no tiene privilegios DDL.
- **Aislamiento Estricto de Conexión:** Se revoca el privilegio `CONNECT` de `PUBLIC` en cada base de datos (`REVOKE CONNECT ON DATABASE <db> FROM PUBLIC`), impidiendo que usuarios de un microservicio puedan establecer conexiones TCP a bases de datos ajenas.
- **Superusuario:** El usuario `postgres` únicamente se emplea para la inicialización y el healthcheck del motor. Ningún microservicio se conecta como superusuario.
- **Restricción de Puertos:** Todos los puertos publicados en el host están enlazados a la interfaz `127.0.0.1` (loopback), eliminando la exposición indebida en redes LAN o Wi-Fi.

---

## 3. Requisitos Previos

- **Docker Desktop** (Engine 20.10+ / Compose v2+). En Windows, habilitado con el backend WSL 2.
- Archivo de entorno `.env` en la raíz del repositorio (creado a partir de `.env.example`).

---

## 4. Puesta en Marcha

### 4.1 Configuración Inicial de Variables de Entorno
Antes del primer inicio, copie la plantilla y complete cada password con un valor aleatorio único (por ejemplo, 32 bytes hexadecimales generados localmente). No reutilice valores de otros entornos.

```bash
cp .env.example .env
```
Compose lee `.env` automáticamente. Las variables `*_PASSWORD` vacías son intencionales: el arranque falla con un mensaje claro hasta que se proporcionen valores.
Para ejecutar servicios Java desde una terminal, exporte las variables de `.env` al proceso. En Bash: `set -a; . ./.env; set +a`. En PowerShell, importe las asignaciones del archivo al entorno del proceso antes de invocar Maven.

```powershell
$localSettings = Get-Content .env | Where-Object { $_ -match '^[A-Za-z_][A-Za-z0-9_]*=' } | ConvertFrom-StringData
foreach ($entry in $localSettings.GetEnumerator()) { Set-Item "Env:$($entry.Key)" $entry.Value }
```

### 4.2 Iniciar los Contenedores
Para iniciar todos los servicios en segundo plano:

```bash
docker compose up -d
```

### 4.3 Verificar el Estado de los Servicios
Para consultar si los contenedores están corriendo y saludables (`healthy`):

```bash
docker compose ps
```

### 4.4 Monitorear Logs
Para ver los registros en tiempo real:

```bash
# Todos los servicios
docker compose logs -f

# Un servicio específico
docker compose logs -f postgres
docker compose logs -f redis
docker compose logs -f rabbitmq
```

### 4.5 Detener los Servicios
Para detener la infraestructura preservando todos los datos:

```bash
docker compose down
```

> [!CAUTION]
> **NUNCA** ejecute `docker compose down -v` a menos que desee purgar y destruir permanentemente las bases de datos y colas de prueba. Los volúmenes persistentes (`scs_pgdata`, `scs_redisdata`, `scs_rabbitmqdata`) conservan los datos entre reinicios.

---

## 5. Matriz de Conexión y Credenciales (Entorno de Desarrollo)

### 5.1 PostgreSQL

| Base de Datos | Rol DDL (Flyway) | Contraseña DDL | Rol Runtime (App) | Contraseña Runtime |
| :--- | :--- | :--- | :--- | :--- |
| `identity_db` | `identity_admin` | `${IDENTITY_DB_ADMIN_PASSWORD}` | `identity_app` | `${IDENTITY_DB_PASSWORD}` |
| `judicial_db` | `judicial_admin` | `${JUDICIAL_DB_ADMIN_PASSWORD}` | `judicial_app` | `${JUDICIAL_DB_PASSWORD}` |
| `reports_db` | `reports_admin` | `${REPORTS_DB_ADMIN_PASSWORD}` | `reports_app` | `${REPORTS_DB_PASSWORD}` |
| `notifications_db` | `notifications_admin` | `${NOTIFICATIONS_DB_ADMIN_PASSWORD}` | `notifications_app` | `${NOTIFICATIONS_DB_PASSWORD}` |

- **Host:** `localhost`
- **Puerto:** `5432`
- **Superusuario de Inicialización:** `postgres`; password desde `POSTGRES_SUPERUSER_PASSWORD`.

### 5.2 Redis

- **Host:** `localhost`
- **Puerto:** `6379`
- **Password:** variable `REDIS_PASSWORD`.
- **Persistencia:** AOF (`appendonly yes`) montado en volumen `scs_redisdata`.

### 5.3 RabbitMQ

- **Host:** `localhost`
- **Puerto AMQP:** `5672`
- **Consola Web de Administración:** `http://localhost:15672`
- **Usuario:** `rabbit_dev`
- **Password:** variable `RABBITMQ_PASSWORD`.
- **Persistencia:** Mnesia montado en volumen `scs_rabbitmqdata`.

---

## 6. Pruebas de Conectividad y Salud Manual

### 6.1 Probar PostgreSQL
```bash
# Verificar existencia de bases de datos
docker compose exec -T postgres psql -U postgres -d identity_db -c "\l"

# Probar conexión con usuario de aplicación
docker compose exec -T postgres psql -U identity_app -d identity_db -c "SELECT current_user, current_database();"
```

### 6.2 Probar Redis
```bash
docker compose exec -T redis sh -c 'redis-cli -a "$REDIS_PASSWORD" ping'
# Respuesta esperada: PONG
```

### 6.3 Probar RabbitMQ
```bash
# Diagnóstico de salud CLI
docker compose exec -T rabbitmq rabbitmq-diagnostics -q ping

# Probar API de administración HTTP
curl -u "$RABBITMQ_USER:$RABBITMQ_PASSWORD" http://localhost:15672/api/overview
```

---

## 7. Integración con Microservicios

Para conectar `identity-service` ejecutado localmente contra este entorno Docker Compose:

```bash
cd services/identity-service
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

El perfil `dev` (`application-dev.yml`) está preconfigurado para:
- PostgreSQL: `jdbc:postgresql://localhost:5432/identity_db`
- Flyway: usuario `identity_admin`
- Runtime: usuario `identity_app`
- Redis: `localhost:6379`, autenticado mediante la variable `REDIS_PASSWORD`.
