# 01 — Arquitectura del Sistema y Especificación de Diseño (SDD)

**Sistema:** Sistema Web de Consulta y Seguimiento de Depósitos Judiciales (**SCS**) — Corte Superior de Justicia de Ayacucho  
**Base verificada:** rama `main`, commit `9227e35` (tras la fusión de M1/PR #4 y M2/PR #5); el contenido descrito no cambia en `cf860d8` (PR #6, solo scripts k6).  
**Alcance documental:** Arquitectura implementada realmente en código fuente, distinguiendo explícitamente componentes **implementados**, **parciales** y **planificados/pendientes**.  
**Specs SDD por módulo (requirements → design → tasks):** [`specs/`](../../specs/README.md).  
**Origen del SDD (*as-built*):** el diseño original, previo al desarrollo, es [Documento_Original_v0.docx](../Documento_Original_v0.docx) (requisitos `RF-01..RF-40`, `RNF-01..RNF-20`, casos de uso `CU-01..CU-40`, criterios de aceptación, modelo de datos y diagramas de diseño). Este SDD (documentos `01..04`) se **consolidó a posteriori a partir de ese diseño y del código implementado**; no afirma que su contenido existiera tal cual antes del desarrollo. La trazabilidad requisito → diseño → implementación → verificación está en [04 — Trazabilidad de requisitos](./04-trazabilidad-requisitos.md) (§3), y la comparación entre el diseño original y lo construido, junto con los criterios de aceptación, en sus §7 y §8.

---

## 1. Propósito, alcance, problema y objetivos

### 1.1. Problema y propósito
El seguimiento de expedientes judiciales, depósitos, asociaciones de beneficiarios y solicitudes de cambio exige trazabilidad estricta, segregación de funciones y control de acceso por rol. El sistema **SCS** centraliza la gestión operativa interna (personal judicial, validadores y administradores) y la consulta segura de sus propios expedientes y depósitos por parte del beneficiario final, manteniendo un flujo de auditoría e ingesta de eventos desacoplado.

### 1.2. Objetivos del sistema
1. Autenticar usuarios internos y beneficiarios mediante **JWT RS256** con rotación de *refresh tokens* y validación distribuida por **JWKS**.
2. Garantizar control de acceso granular (**RBAC** por roles y *authorities*) y **principio de cuatro ojos** en solicitudes de cambio y revocación de asociaciones.
3. Aislar datos de identidad, dominio judicial y proyecciones de lectura en **bases de datos lógicas independientes** en PostgreSQL 16.
4. Propagar cambios del dominio judicial hacia proyecciones de lectura en `reports-service` mediante **Transactional Outbox** y **RabbitMQ** con entrega *at-least-once* e **Inbox durable** idempotente.
5. Proveer reportes informativos descargables en PDF para beneficiarios sin atribuirles valor de certificado oficial ni autorización de cobro (ver [ADR-015](../decisiones/ADR-015-generacion-reportes-depositos-judicial-service.md)).

### 1.3. Exclusiones y supuestos explícitos
- **Sin integración con sistemas externos productivos:** no existe integración implementada con **SIJ** (Sistema Integrado Judicial) ni con el **Banco de la Nación**.
- **Alcance de reportes PDF:** los reportes en `judicial-service` (`MisDepositosReporteController`) son exclusivamente **informativos**; no constituyen certificados oficiales ni órdenes/autorizaciones de cobro, y su hash SHA-256 (cuando aplica) es verificación de integridad, nunca firma digital ni prueba de autoría.
- **Notificaciones:** en `docker/postgres/01-init-databases.sql` se aprovisiona `notifications_db`, pero **no existe** un microservicio `notifications-service` implementado en `services/` ni en `compose.yaml`.

---

## 2. Actores y casos de uso principales

| Actor | Rol / Contexto | Casos de uso principales implementados |
|---|---|---|
| **Beneficiario** | `BENEFICIARIO` | Inicio de sesión, recuperación de contraseña, consulta paginada de `mis-expedientes` y `mis-depositos`, historial de depósito y descarga de reporte PDF informativo (`MisConsultasBeneficiarioController`, `MisDepositosReporteController`). |
| **Personal Judicial** | `PERSONAL_JUDICIAL` | Consulta de expedientes, registro de depósitos/beneficiarios, vinculación usuario-beneficiario, registro de solicitudes de cambio y subsanación (`ExpedienteController`, `DepositoController`, `BeneficiarioController`, `AsociacionController`, `SolicitudCambioController`). |
| **Personal Validador** | `PERSONAL_VALIDADOR` | Bandeja `/solicitudes-cambio/pendientes` con filtro `tipoCambio`, aprobación, observación y rechazo bajo regla de cuatro ojos (validador distinto al solicitante). |
| **Administrador** | `ADMINISTRADOR` | Gestión de usuarios, roles y permisos, auditoría IAM (`/api/v1/audit/events`), consultas de reportes de trazabilidad y estado/métricas de eventos (`/api/v1/reports/**`). |

---

## 3. Capacidades del sistema (estado real)

> Los identificadores `RF-xx` y `RNF-xx` se reservan para los requisitos originales de `Documento_Original_v0.docx`. Las capacidades de esta tabla se identifican como `CAP-xx` (antes numeradas aquí como `RF-01..RF-05` y `RNF-01..RNF-03`); su relación con los requisitos originales está en [04 §4](./04-trazabilidad-requisitos.md#4-capacidades-del-sdd-cap-xx-y-su-relación-con-los-requisitos-originales).

| Capacidad | Descripción | Estado | Evidencia en código |
|---|---|---|---|
| **CAP-01** | Autenticación JWT RS256, `refresh` con detección de compromiso y `logout` | **Implementado** | `identity-service/.../AuthController.java`, `TokenServiceImpl.java` |
| **CAP-02** | Protección anti-fuerza bruta y límite de recuperación de contraseña | **Implementado** | `BruteForceProtectionServiceImpl.java`, `PasswordRecoveryRateLimitServiceImpl.java` (Redis) |
| **CAP-03** | Gestión de expedientes, depósitos, beneficiarios, asociaciones y solicitudes cuatro ojos | **Implementado** | `judicial-service/.../controller/*.java`, `V1..V13*.sql` |
| **CAP-04** | Portal de beneficiario (`/mis-expedientes`, `/mis-depositos`, PDF informativo) y bandeja `/pendientes` | **Implementado** | `MisConsultasBeneficiarioController.java`, `MisDepositosReporteController.java`, `frontend/src/components/judicial/SolicitudesValidacionPanel.tsx` |
| **CAP-05** | Proyección asíncrona de eventos judiciales en `reports-service` | **Implementado** | `OutboxPublisherService.java` -> RabbitMQ -> `ExpedienteEventoConsumer.java` / `InboxEventProcessor.java` |
| **CAP-06** | Desacoplamiento de datos por servicio (`identity_db`, `judicial_db`, `reports_db`) | **Implementado** | `docker/postgres/01-init-databases.sql`, Flyway independiente por servicio |
| **CAP-07** | Validación de JWT en Gateway + saneamiento de cabeceras suplantadas | **Implementado** | `api-gateway/.../SecurityConfig.java`, `UntrustedIdentityHeadersGlobalFilter.java` |
| **CAP-08** | Observabilidad centralizada (Prometheus/Grafana/Loki) y caché de lectura Redis | **Parcial / Planificado** | `/actuator/prometheus` solo en `identity` y `judicial`, restringido a `ROLE_ADMINISTRADOR` desde M2 (PR #5); sin stack Prometheus/Grafana/Loki ni `@Cacheable` |

---

## 4. Arquitectura de alto y bajo nivel

### 4.1. Responsabilidades de cada componente
- **`frontend/` (React 19 + TypeScript + Vite):** SPA preparada para servirse con Nginx (`frontend/Dockerfile`); diseño previsto para producción, sin despliegue productivo realizado. Consume exclusivamente `api-gateway` (`/api/v1/**`).
- **`services/api-gateway/` (Spring Cloud Gateway WebFlux, puerto `8080`):** único punto de entrada HTTP. Valida JWT contra JWKS, elimina cabeceras `X-User*`, `X-Roles`, `X-Authorities`, `X-Forwarded-User`, `X-Diagnostic-Key`, propaga `X-Correlation-Id` y enruta por prefijo de ruta.
- **`services/identity-service/` (Spring Boot, puerto `8081`):** emite JWT RS256 (TTL `900s`), publica `/.well-known/jwks.json`, gestiona *refresh tokens* (`7` días), recuperación de contraseña, usuarios/roles/permisos, auditoría IAM y protección Redis anti-abuso.
- **`services/judicial-service/` (Spring Boot, puerto `8082`):** núcleo transaccional del dominio judicial (expedientes, depósitos, beneficiarios, asociaciones, solicitudes cuatro ojos, reportes PDF informativos y tabla `outbox_event`).
- **`services/reports-service/` (Spring Boot, puerto `8083`):** consumidor AMQP (`ExpedienteEventoConsumer`) con *Inbox durable*, *fencing tokens*, detección de anomalías/colisiones causales, DLQ Outbox y consultas de trazabilidad/resumen. En código (`ExpedienteEventoConsumer.java`), el listener define `autoStartup = "${app.rabbitmq.listener.enabled:false}"`, por lo que está **desactivado por defecto** y requiere activación explícita (`RABBITMQ_LISTENER_ENABLED=true`) y validación en runtime.

### 4.2. Comunicación y separación de bases de datos
- **Síncrona:** HTTP/REST JSON (`frontend` -> `api-gateway` -> microservicios; y lectura `JWKS` desde Gateway/servicios hacia `identity-service:8081/.well-known/jwks.json`).
- **Asíncrona:** `judicial-service` persiste eventos en `outbox_event` dentro de la misma transacción JPA y los publica en el exchange `scs.judicial.events` (Topic) de **RabbitMQ**; `reports-service` consume la cola `scs.judicial.expediente-eventos.queue`.
- **Bases de datos (`compose.yaml` + `01-init-databases.sql`):** instancia PostgreSQL 16 compartida en desarrollo local con 3 bases lógicas activas (`identity_db`, `judicial_db`, `reports_db`) y roles separados por servicio (`*_admin` / `*_migrator` para Flyway y `*_app` para runtime).

### 4.3. Infraestructura local y despliegue
- `compose.yaml` levanta los servicios base (`postgres:16-alpine`, `redis:7-alpine`, `rabbitmq:3-management-alpine`) en la red bridge `scs_network` vinculados a `127.0.0.1`.
- Los microservicios Java usan `Dockerfile.backend` (Java 21 Temurin JRE, usuario no-root `10001:10001`, healthcheck `/actuator/health`).
- Para pruebas aisladas de carga se diseñó un archivo Compose específico (`compose.k6.yaml`), que **no está publicado en `main`** (tampoco el perfil `k6` de los servicios ni la migración `V14`; ver [ADR-016](./decisions/ADR-016-identificador-sintetico-beneficiario-k6.md)); véase `docs/k6/infrastructure-readiness-01.md`.

---

## 5. Diagramas de arquitectura (Mermaid)

### 5.1. Contexto del sistema

```mermaid
flowchart LR
    Beneficiario["Beneficiario (Portal Web)"]
    Operador["Personal Judicial / Validador / Admin"]
    SCS["Sistema SCS (Gateway + 3 Microservicios)"]
    Beneficiario -->|"HTTPS / REST + JWT"| SCS
    Operador -->|"HTTPS / REST + JWT"| SCS
```

### 5.2. Diagrama de contenedores

```mermaid
flowchart TB
    SPA["Frontend SPA (React 19 / Nginx)"]
    GW["API Gateway (Spring Cloud Gateway :8080)"]
    ID["Identity Service (:8081)"]
    JUD["Judicial Service (:8082)"]
    REP["Reports Service (:8083)"]
    PG_ID[("PostgreSQL: identity_db")]
    PG_JUD[("PostgreSQL: judicial_db")]
    PG_REP[("PostgreSQL: reports_db")]
    REDIS[("Redis 7 (Rate Limit / Brute Force)")]
    RMQ["RabbitMQ 3 (scs.judicial.events)"]

    SPA -->|"REST /api/v1/**"| GW
    GW -->|"JWT / JWKS"| ID
    GW -->|"Rutas IAM"| ID
    GW -->|"Rutas Judiciales y Portal"| JUD
    GW -->|"Rutas Reportes"| REP
    ID --> PG_ID
    ID --> REDIS
    JUD --> PG_JUD
    REP --> PG_REP
    JUD -->|"Outbox Publisher (AMQP)"| RMQ
    RMQ -->|"Consumer (expediente-eventos.queue)"| REP
```

### 5.3. Diagrama de componentes principales (Backend)

```mermaid
flowchart LR
    subgraph GW["api-gateway"]
        GW_SEC["SecurityConfig (JWT ResourceServer)"]
        GW_HDR["UntrustedIdentityHeadersGlobalFilter"]
        GW_COR["CorrelationIdGlobalFilter"]
    end
    subgraph JUD["judicial-service"]
        JUD_CTRL["Controllers REST + @PreAuthorize"]
        JUD_SVC["Services (Cuatro Ojos / Dominio)"]
        JUD_OUT["OutboxPublisherService + Sweeper"]
    end
    subgraph REP["reports-service"]
        REP_CON["ExpedienteEventoConsumer"]
        REP_ING["InboxEventProcessor + EventIngestionService"]
        REP_CTRL["ExpedienteReportController"]
    end
    GW_SEC --> GW_HDR --> GW_COR --> JUD_CTRL
    JUD_CTRL --> JUD_SVC --> JUD_OUT
    JUD_OUT -->|"AMQP"| REP_CON --> REP_ING
    GW_COR --> REP_CTRL
```

### 5.4. Secuencia de consulta de información (Portal / Bandeja)

```mermaid
sequenceDiagram
    actor U as Usuario / Beneficiario
    participant FE as Frontend SPA
    participant GW as API Gateway
    participant ID as Identity Service
    participant JUD as Judicial Service

    U->>FE: Inicia sesión o consulta bandeja/portal
    FE->>GW: POST /api/v1/auth/login
    GW->>ID: Reenvía credenciales
    ID-->>FE: Access Token (RS256, 15m) + Refresh Token (7d)
    FE->>GW: GET /api/v1/mis-expedientes (o /solicitudes-cambio/pendientes)
    GW->>GW: Valida firma JWT vía JWKS y limpia cabeceras X-User*
    GW->>JUD: Reenvía petición autenticada + X-Correlation-Id
    JUD->>JUD: Valida JWT + @PreAuthorize y consulta judicial_db
    JUD-->>FE: 200 OK (PageResponse JSON)
```

### 5.5. Secuencia de publicación de cambios y proyección en Reports

> **Nota operativa:** el flujo siguiente representa el diseño implementado en código; su consumo automático en `reports-service` permanece desactivado por defecto (`autoStartup = "${app.rabbitmq.listener.enabled:false}"` en `ExpedienteEventoConsumer.java`) hasta que se habilite explícitamente en tiempo de ejecución.

```mermaid
sequenceDiagram
    participant JUD_SVC as Judicial Service
    participant JUD_DB as PostgreSQL (judicial_db)
    participant PUB as OutboxPublisherService
    participant RMQ as RabbitMQ (scs.judicial.events)
    participant CON as ExpedienteEventoConsumer
    participant INBOX as EventIngestionService / Inbox
    participant REP_DB as PostgreSQL (reports_db)

    JUD_SVC->>JUD_DB: Transacción única: entidad + fila outbox_event
    PUB->>JUD_DB: Reserva lote (FOR UPDATE SKIP LOCKED + fencing)
    PUB->>RMQ: Publica JudicialEventEnvelope (mandatory=true + confirms)
    RMQ-->>PUB: Publisher Confirm ACK
    PUB->>JUD_DB: Marca outbox_event como publicado
    RMQ->>CON: Entrega mensaje a scs.judicial.expediente-eventos.queue
    CON->>INBOX: Procesa con lease/fencing y deduplicación por event_id
    INBOX->>REP_DB: Persiste proyección / anomalía y confirma ACK
```
