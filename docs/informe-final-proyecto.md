# Informe Final del Proyecto — Sistema Web de Consulta y Seguimiento de Depósitos Judiciales (SCS)

---

## 1. Portada y datos generales

- **Proyecto:** Sistema Web de Consulta y Seguimiento de Depósitos Judiciales (**SCS**)
- **Naturaleza del proyecto:** Proyecto aplicado de ingeniería y desarrollo de software
  - **Producto:** Sistema web distribuido para consulta y seguimiento de depósitos judiciales
  - **Trabajo realizado:** Análisis, diseño, desarrollo, integración y validación del software
  - **Resultado:** Sistema implementado con evidencias de pruebas y limitaciones documentadas
- **Entidad de referencia:** Corte Superior de Justicia de Ayacucho (CSJ Ayacucho)
- **Repositorio de trabajo:** `TASK-62K-rewrite` (rama `task-62e-sanitized`, HEAD `012ecdddd623f2a511e5c7eebaae3a0862833028` durante la consolidación y la verificación local). El paquete documental se publicó después en el commit `285305a9b22ad153e534da66a2da082f32b8d4a2` (14/12/2026, PR #1), que solo añade documentación y conserva el mismo código.
- **Fecha de consolidación:** 1 de diciembre de 2026
- **Actualización:** 13 de diciembre de 2026: pruebas de carga locales con k6 (§15.3); ejecuciones históricas de integración y de Vitest posteriores a `TASK-68` (§15.2); estado de CI/CD, dominio, DNS y CDN (§6.2, §16) y escalabilidad (§17); 14 de diciembre de 2026: resultados de CI en GitHub Actions sobre el código publicado (§15.4, §16)
- **Stack tecnológico:** Java 21, Spring Boot 3.3.6, Spring Cloud Gateway, PostgreSQL 16, Redis 7, RabbitMQ 3, Flyway, React 19, TypeScript, Vite 8, Vitest, Docker Compose

> **Nota sobre el alcance de esta documentación (14/12/2026)**
>
> - La documentación describe el **estado local verificado del 13 y 14 de diciembre de 2026**.
> - Parte del código, las migraciones y la configuración que se describen **no está incorporada en HEAD ni publicada en el repositorio** (por ejemplo, las migraciones `V14` y `V15` de `judicial_db`, los componentes del perfil `k6` y el lanzador de `performance/k6/`).
> - Las pruebas documentadas corresponden al **árbol local utilizado en cada ejecución**, no necesariamente al contenido de HEAD.
> - `ADR-016` y los documentos de infraestructura `k6` describen diseño, preparación y resultados expresamente identificados; **no acreditan despliegue productivo ni ejecución en infraestructura externa**.
> - Este paquete documental **no debe interpretarse como una publicación íntegra del código fuente descrito**.

---

## 2. Resumen ejecutivo

El Sistema Web de Consulta y Seguimiento de Depósitos Judiciales (**SCS**) implementa una arquitectura orientada a microservicios y portal web SPA para gestionar el ciclo de vida de expedientes, depósitos judiciales, asociaciones de beneficiarios y solicitudes de cambio bajo el principio de **cuatro ojos**, además de permitir la consulta segura por parte de los beneficiarios y la proyección asíncrona de eventos hacia un servicio de reportes.

Durante la ejecución del proyecto se implementaron y verificaron offline cuatro servicios backend (`api-gateway`, `identity-service`, `judicial-service`, `reports-service`) y el cliente frontend (`frontend/`), junto con su documentación arquitectónica (`docs/architecture/01..03.md`), decisiones de arquitectura (`ADR-015`, `ADR-016`) y preparación controlada para pruebas de carga (`TASK-64J`).

En la verificación offline consolidada **TASK-68** (01/12/2026) se ejecutaron **904 pruebas automatizadas** (**903 aprobadas**, **1 error de entorno loopback** en `RestClientIdentityUserClientTest` de `judicial-service` atribuible a restricción de sockets del sandbox, **0 omitidas**), incluidas **120/120** pruebas Vitest, con **0 errores** en `oxlint` y compilación `tsc -b && vite build` exitosa. Permanecen como pendientes de entorno/infraestructura una ejecución completa de la integración con Testcontainers sobre el árbol local, que incluye código no publicado (solo existen ejecuciones históricas parciales, §15.2.1; para el código publicado, véase §15.4), las pruebas E2E en navegador real, la ejecución en runtime de `TASK-64K` (**`NO APTO`**), el despliegue continuo (CD) y el despliegue productivo, así como dominio, DNS y CDN (**no implementados**).

El 14 de diciembre de 2026, la CI de GitHub Actions del PR #1 (run `49290341483`, commit `285305a9b22ad153e534da66a2da082f32b8d4a2`) ejecutó sobre el código publicado **1207 pruebas** (1087 de backend y 120 de frontend), con **0 fallos, 0 errores y 0 omitidas** según los informes de sus artefactos (§15.4). De ellas, 356 pertenecen a suites de integración o E2E: 283 en clases que declaran Testcontainers y 73 sin contenedores. Esta evidencia corresponde al código publicado en el PR, no al árbol local ni a las clases que solo existen en él. La ejecución posterior a la fusión en `main` (run `49292353860`) falló en `api-gateway` y `judicial-service`, con causa no verificada. La ejecución posterior a la fusión del PR #2 (run `49308722143`) consta como aprobada, con las mismas 1207 pruebas verificadas en sus informes (§15.4.1).

El 13 de diciembre de 2026 se ejecutaron además **pruebas de carga locales controladas con k6** (§15.3): en un portátil, perfil `dev`, un único token y beneficiario y dos endpoints de lectura, el sistema sostuvo mesetas reales de 91 s con **15 VUs** (2.654 peticiones, ≈ 29,2 peticiones/s, p95 29,4 ms) y **20 VUs** (3.524 peticiones, ≈ 38,7 peticiones/s, p95 33,7 ms), **sin errores HTTP**. Son mediciones locales y acotadas: no equivalen a usuarios reales ni a un entorno productivo.

---

## 3. Introducción

La gestión de depósitos judiciales requiere controles estrictos de identidad, separación de funciones entre quien registra y quien valida, y trazabilidad inmutable de cada cambio de estado. El presente informe consolida la solución diseñada e implementada en el repositorio `TASK-62K-rewrite`, distinguiendo con rigor técnico entre capacidades **implementadas**, **verificadas mediante pruebas**, **diseñadas/documentadas**, **parcialmente demostradas**, **pendientes** y **no implementadas**.

---

## 4. Planteamiento del problema y justificación

El proyecto aborda la siguiente problemática: la consulta por parte de los beneficiarios y la coordinación operativa interna del seguimiento de depósitos judiciales carecen de un portal unificado con trazabilidad auditable, exponiendo riesgos de desactualización, modificaciones unilaterales sin doble control y falta de aislamiento entre la identidad del usuario y los registros del dominio judicial.

**Documento de requisitos y diseño de partida.** [Documento_Original_v0.docx](./Documento_Original_v0.docx) es la especificación de requisitos y diseño elaborada al inicio del proyecto (alcance, requerimientos funcionales y no funcionales, reglas de negocio, casos de uso, modelos UML y de datos, arquitectura y despliegue propuestos). Es un documento académico de diseño y referencia: **no** es un documento oficial de la Corte Superior de Justicia de Ayacucho ni del Poder Judicial, sus ejemplos usan datos ficticios y **no** constituye evidencia de que sus funcionalidades estén implementadas. Describe componentes que **no forman parte de la implementación actual** y que este informe no presenta como operativos: el servicio de notificaciones, el módulo de solicitud y gestión de constancias oficiales, el dominio, DNS y CDN, el stack de observabilidad (Prometheus, Grafana y alertas), el despliegue continuo (CD) y la caché de consultas en Redis. Lo efectivamente implementado se describe en §6.1, §9 y en los documentos de arquitectura del §21; las exclusiones, en §6.2, y las limitaciones, en §18.

La solución se justifica mediante:
1. **Seguridad y segregación de funciones:** autenticación centralizada **JWT RS256** con **JWKS**, permisos granulares **RBAC** y regla de **cuatro ojos** para modificaciones y revocaciones.
2. **Desacoplamiento de datos y proyecciones:** separación de esquemas (`identity_db`, `judicial_db`, `reports_db`) y propagación confiable de eventos mediante **Transactional Outbox** y **RabbitMQ** con **Inbox durable**.
3. **Transparencia hacia el beneficiario:** portal dedicado para consultar sus propios expedientes, depósitos e historial, y descargar reportes PDF estrictamente informativos.

---

## 5. Objetivos

- **Objetivo general:** Diseñar e implementar un sistema web distribuido, seguro y auditable para la consulta y seguimiento de depósitos judiciales de la Corte Superior de Justicia de Ayacucho.
- **Objetivos específicos:**
  1. Implementar autenticación y autorización centralizada mediante JWT RS256, rotación de *refresh tokens* y control de fuerza bruta en Redis (`identity-service`).
  2. Implementar el núcleo transaccional de expedientes, depósitos, asociaciones y solicitudes de cambio con principio de cuatro ojos (`judicial-service`).
  3. Propagar eventos de dominio de forma confiable (*at-least-once*) hacia un servicio desacoplado de reportes y trazabilidad con deduplicación e idempotencia (`reports-service`).
  4. Construir una interfaz SPA accesible con rutas protegidas por rol/autoridad (`frontend`).
  5. Documentar la arquitectura, contratos, estrategia de pruebas y plan de infraestructura reproducible del sistema.

---

## 6. Alcance y exclusiones

### 6.1. Alcance implementado
- Cuatro servicios Spring Boot (`api-gateway`, `identity-service`, `judicial-service`, `reports-service`) y una SPA React (`frontend`).
- Persistencia relacional con migraciones Flyway versionadas publicadas en `main`: `V1..V9` en `identity_db`, `V1..V13` en `judicial_db` y `V1..V8` en `reports_db`. Las migraciones `V14` y `V15` de `judicial_db` existen solo en el árbol local y **no** forman parte del código publicado (§10).
- Flujo completo de autenticación, RBAC, cuatro ojos (`/api/v1/solicitudes-cambio/pendientes`), portal de beneficiario (`/api/v1/mis-expedientes`, `/api/v1/mis-depositos`), reportes PDF informativos y mensajería Outbox/Inbox.

### 6.2. Exclusiones explícitas
- **Sin integración con SIJ ni Banco de la Nación:** no existe conexión implementada con el Sistema Integrado Judicial ni con entidades bancarias externas.
- **Alcance de los reportes PDF:** los PDFs generados en `MisDepositosReporteController` ([ADR-015](./decisiones/ADR-015-generacion-reportes-depositos-judicial-service.md)) son **exclusivamente informativos**; **no** constituyen certificados institucionales oficiales ni autorizaciones de cobro, y ningún hash SHA-256 equivale a firma digital o prueba de autoría.
- **Sin servicio de notificaciones:** aunque `01-init-databases.sql` crea `notifications_db`, `notifications-service` **no está implementado**.
- **Sin módulo de constancias oficiales:** la solicitud y gestión de constancias oficiales figura en el documento de diseño de partida (§4), pero **no está implementada**: `identity_db` solo siembra el permiso `CONSTANCIA_SOLICITAR` (migración `V6`), sin endpoints ni interfaz que lo usen. Los PDF del sistema son reportes informativos, no constancias.
- **Sin dominio público, DNS, TLS público ni CDN:** no existe configuración de dominio ni distribución por CDN; `https://pj.ayacucho.gob.pe/identity` es solo el emisor lógico (`iss`) de los JWT configurado en los servicios, no un dominio desplegado.
- **Sin despliegue productivo:** solo existe configuración local en [compose.yaml](../compose.yaml) y planificación pausada de entorno desechable k6.

---

## 7. Metodología y proceso de desarrollo

El proyecto siguió un desarrollo incremental por dominios y tareas trazables (`TASK-JUD-*`, `TASK-RBAC-*`, `TASK-64J`, `TASK-66`, `TASK-68`), apoyado en:
- **Registros de decisiones arquitectónicas:** [ADR-015](./decisiones/ADR-015-generacion-reportes-depositos-judicial-service.md) y [ADR-016](./architecture/decisions/ADR-016-identificador-sintetico-beneficiario-k6.md).
- **Seguridad y contratos verificados desde el código:** validaciones `@PreAuthorize`, saneamiento de cabeceras en Gateway y pruebas unitarias/MockMvc.
- **Revisiones técnicas independientes de solo lectura:** auditorías sobre seguridad, readiness de infraestructura, evaluación de costos y documentación arquitectónica.

---

## 8. Requerimientos funcionales y no funcionales

El detalle completo y su trazabilidad al código se encuentran en [01-arquitectura-sistema-y-sdd.md](./architecture/01-arquitectura-sistema-y-sdd.md) (§3):

- **Funcionales implementados:**
  - `RF-01`: Autenticación RS256, rotación/detección de compromiso en `refresh` y `logout`.
  - `RF-02`: Bloqueo por fuerza bruta y rate-limiting en recuperación de contraseña (Redis).
  - `RF-03`: Gestión de expedientes, depósitos versionados, beneficiarios, asociaciones y solicitudes cuatro ojos.
  - `RF-04`: Portal del beneficiario (`/mis-expedientes`, `/mis-depositos`, PDF informativo) y bandeja `/pendientes` con filtro `tipoCambio` y RBAC.
  - `RF-05`: Publicación Outbox y proyección/ingesta asíncrona en `reports-service`.
- **No funcionales:**
  - `RNF-01`: Aislamiento de bases de datos por servicio (**implementado**).
  - `RNF-02`: Validación JWT en Gateway y eliminación de cabeceras `X-User*` no confiables (**implementado**).
  - `RNF-03`: Observabilidad centralizada y Cache-Aside (**parcial / planificado**, ver §17).

---

## 9. Arquitectura del sistema

La especificación completa SDD y sus cinco diagramas Mermaid residen en [01-arquitectura-sistema-y-sdd.md](./architecture/01-arquitectura-sistema-y-sdd.md) (§4–5). De forma resumida:

```mermaid
flowchart TB
    SPA["Frontend SPA (React 19 / Nginx)"]
    GW["API Gateway (:8080)"]
    ID["Identity Service (:8081)"]
    JUD["Judicial Service (:8082)"]
    REP["Reports Service (:8083)"]
    PG_ID[("identity_db")]
    PG_JUD[("judicial_db")]
    PG_REP[("reports_db")]
    REDIS[("Redis 7")]
    RMQ["RabbitMQ 3 (scs.judicial.events)"]

    SPA -->|"REST + JWT"| GW
    GW -->|"JWKS / IAM"| ID
    GW -->|"Judicial y Portal"| JUD
    GW -->|"Reportes"| REP
    ID --> PG_ID
    ID --> REDIS
    JUD --> PG_JUD
    REP --> PG_REP
    JUD -->|"Outbox (at-least-once)"| RMQ
    RMQ -->|"Consumidor (desactivado por defecto)"| REP
```

- **Vista de contexto y contenedores:** SPA única consumiendo `api-gateway`, que enruta hacia `identity-service`, `judicial-service` y `reports-service`.
- **Componentes y flujos principales:** flujo síncrono REST/JWT con `X-Correlation-Id` y flujo asíncrono Outbox -> RabbitMQ -> Inbox (`ExpedienteEventoConsumer` configurado con `autoStartup = "${app.rabbitmq.listener.enabled:false}"`).

---

## 10. Diseño de datos

Cada microservicio posee su propia base de datos lógica en PostgreSQL 16 ([01-init-databases.sql](../docker/postgres/01-init-databases.sql)) y roles separados para migración Flyway (`*_admin`/`*_migrator`) y ejecución (`*_app`):

| Base de datos | Servicio | Migraciones | Tablas reales observadas en Flyway |
|---|---|---|---|
| **`identity_db`** | `identity-service` | `V1..V9` | `usuario`, `rol`, `permiso`, `usuario_rol`, `rol_permiso`, `refresh_token`, `auditoria_identity`, `password_reset_token`. |
| **`judicial_db`** | `judicial-service` | `V1..V13` publicadas en `main`; `V14` y `V15` solo en el árbol local | `beneficiario` (en el árbol local, no publicado: `V14` añade `tipo_identidad` y `V15` la identidad `DEMO_DEV` exclusiva para datos ficticios del perfil `dev`), `expediente`, `beneficiario_expediente`, `deposito_judicial`, `deposito_version`, `solicitud_cambio`, `historial_deposito`, `outbox_event`, `auditoria_judicial`, `mensaje_consumido`, `auditoria_reporte_descarga`. |
| **`reports_db`** | `reports-service` | `V1..V8` | Esquema `reports`: `inbox_recepcion_amqp` (particionada), `inbox_deduplicacion`, `evento_candidato`, `anomalia_evento`, `log_auditoria_operacion`, `inbox_dlq_outbox`. |

```mermaid
erDiagram
    EXPEDIENTE ||--o{ DEPOSITO_JUDICIAL : "contiene"
    EXPEDIENTE ||--o{ BENEFICIARIO_EXPEDIENTE : "vincula"
    BENEFICIARIO ||--o{ BENEFICIARIO_EXPEDIENTE : "asociado"
    DEPOSITO_JUDICIAL ||--o{ DEPOSITO_VERSION : "versiona"
    DEPOSITO_JUDICIAL ||--o{ HISTORIAL_DEPOSITO : "registra"
    EXPEDIENTE ||--o{ SOLICITUD_CAMBIO : "origina"
    USUARIO ||--o{ USUARIO_ROL : "posee"
    ROL ||--o{ USUARIO_ROL : "asignado"
    ROL ||--o{ ROL_PERMISO : "agrupa"
    PERMISO ||--o{ ROL_PERMISO : "autoriza"
```

---

## 11. Contratos REST y comunicación asíncrona

Los contratos exactos de endpoints, métodos HTTP, códigos (`200`, `201`, `400`, `401`, `403`, `404`, `409`, `410 Gone` en `POST /api/v1/depositos/{id}/versiones`) y `@PreAuthorize` están documentados en [02-contratos-servicios-y-eventos.md](./architecture/02-contratos-servicios-y-eventos.md):

- **Sobre canónico (`JudicialEventEnvelope`):** `eventId`, `eventType`, `eventVersion`, `occurredAt`, `aggregateType`, `aggregateId`, `aggregateVersion`, `correlationId`, `payload`.
- **Topología RabbitMQ (`JudicialEventRouting`):** exchange durable `scs.judicial.events` (`Topic`) con colas durables y DLX/DLQ dedicados para `depositos` (`judicial.deposito.#`), `solicitudes` (`judicial.solicitud.#`) y `expedientes` (`judicial.expediente.#`).
- **Garantías reales:** publicación **at-least-once** (no *exactly-once*) en `OutboxPublisherService` (`FOR UPDATE SKIP LOCKED`, *fencing token*, `Publisher Confirms`, `mandatory=true`, hasta 5 reintentos con *Full Jitter*); consumo en `reports-service` con *lease/fencing*, canonización RFC 8785, deduplicación por `event_id` y persistencia de anomalías en `REQUIRES_NEW`.

---

## 12. Seguridad, autenticación y autorización RBAC

Documentado en detalle en [03-seguridad-rbac-escalabilidad-observabilidad.md](./architecture/03-seguridad-rbac-escalabilidad-observabilidad.md) (§1):
- **JWT RS256 y JWKS:** `access-token` de `900s` (`15m`), `refresh-token` de `7d` con rotación y detección de reutilización (`TokenCompromisedException`), clave pública servida en `/.well-known/jwks.json`.
- **RBAC:** roles `ADMINISTRADOR`, `PERSONAL_JUDICIAL`, `PERSONAL_VALIDADOR`, `BENEFICIARIO` y 13+ *authorities* granulares verificadas por `@PreAuthorize`.
- **Regla de cuatro ojos:** `SolicitudCambioService` impide autoaprobación; `ASOCIACION_REVOCAR_VALIDAR` se separa de `DEPOSITO_VALIDAR`.
- **Saneamiento en Gateway:** `UntrustedIdentityHeadersGlobalFilter` elimina `X-User*`, `X-Roles`, `X-Authorities`, `X-Forwarded-User` y `X-Diagnostic-Key`.

---

## 13. Implementación Backend y Frontend

- **`api-gateway`:** WebFlux reactivo, enrutamiento declarativo, filtros globales de saneamiento y correlación, `ProblemDetails` sanitizado.
- **`identity-service`:** emisión JWT RS256, gestión de usuarios/roles/permisos, auditoría inmutable (`V7`/`V8`), recuperación de contraseña y protección Redis (`BruteForceProtectionServiceImpl`, `PasswordRecoveryRateLimitServiceImpl`).
- **`judicial-service`:** dominio judicial completo, bandeja paginada `/pendientes`, reportes PDF informativos (`MisDepositosReporteController`), Outbox transaccional y endpoint sintético exclusivo de `@Profile("k6")` (`ADR-016`).
- **`reports-service`:** consumidor AMQP (desactivado por defecto), *Inbox durable*, detección de colisiones causales y consultas de trazabilidad/resumen.
- **`frontend`:** SPA React 19 + TypeScript + Vite (`21` archivos Vitest en `TASK-68`; `81` archivos el 13/12/2026), manejo de `PageResponse`, `AbortController`, renovación silenciosa de sesión y guardas RBAC en rutas y componentes.

---

## 14. Interfaz y experiencia de usuario

Se implementaron **14 páginas** en `frontend/src/pages/`:
- **Públicas / Auth:** `HomePage`, `LoginPage`, `ForgotPasswordPage`, `ResetPasswordPage`, `NotFoundPage`.
- **Operativas / Internas:** `JudicialAreaPage` (incluye `SolicitudesValidacionPanel` con `/pendientes`, filtro `tipoCambio` por RBAC, paginación y recuperación de página vacía, y `AsociacionesPanel`), `ConsultaPage`, `AdminAreaPage`.
- **Portal del Beneficiario (`pages/portal/`):** `BeneficiaryHomePage`, `MisExpedientesPage`, `MiExpedienteDetailPage`, `MisDepositosPage`, `MiDepositoDetailPage`, `BeneficiaryProfilePage`.

---

## 15. Estrategia de pruebas y resultados

### 15.1. Resultados verificados en `TASK-68` (ejecución offline reproducible del 01/12/2026)

| Área / Servicio | Comando / Alcance | Ejecutadas | Aprobadas | Fallos / Errores | Omitidas | Estado |
|---|---|---|---|---|---|---|
| **Frontend — Lint** | `npm.cmd run lint` (`oxlint`) | — | — | `0` errores (`6` warnings) | — | **Exit `0`** |
| **Frontend — Tests** | `npm.cmd test` (`vitest run`, `21` archivos) | **`120`** | **`120`** | `0` / `0` | `0` | **Exit `0`** (`35.37s`) |
| **Frontend — Build** | `npm.cmd run build` (`tsc -b && vite build`) | — | — | `0` | — | **Exit `0`** (`1.22s`) |
| **`api-gateway`** | `mvnw.cmd -o test` (`CorsConfigUnitTest,GatewayFiltersUnitTest`; `ApiGatewayApplicationTests` y `5` `*IntegrationTest` no incluidas) | **`5`** | **`5`** | `0` / `0` | `0` | **Exit `0`** (`20.283s`) |
| **`identity-service`** | `mvnw.cmd -o test` (`AuthenticationServiceTest` sí incluida; `10` `*IntegrationTest` + `1` `*E2eTest` excluidas) | **`352`** | **`352`** | `0` / `0` | `0` | **Exit `0`** (`01:06m`) |
| **`judicial-service`** | `mvnw.cmd -o test` (`21` `*IntegrationTest` + `PostgreSql16JpaValidationTest` excluidas) | **`296`** | **`295`** | `0` / **`1`** | `0` | **Exit `1`** (`55.838s`) |
| **`reports-service`** | `mvnw.cmd -o test` (`16` `*IntegrationTest` + `AbstractPostgreSqlIntegrationTest` excluidas) | **`131`** | **`131`** | `0` / `0` | `0` | **Exit `0`** (`37.221s`) |
| **TOTAL `TASK-68`** | **Frontend + 4 Servicios Backend** | **`904`** | **`903`** | **`0` / `1` error entorno** | **`0`** | **Parcial en Judicial** |

> **Nota sobre el error en `judicial-service`:** `RestClientIdentityUserClientTest.getBeneficiaryEligibility_sinBearer_failClosed:109` arrojó `java.io.IOException: Unable to establish loopback connection` al instanciar `java.net.http.HttpClient` dentro del sandbox de Windows. **No** representa un fallo funcional confirmado ni una prueba aprobada; requiere reejecución fuera del sandbox para su validación definitiva.

### 15.2. Otras pruebas y estado de verificación (no sumadas a `TASK-68`)
- **Python k6 offline (`REMEDIATION-09`):** `77` pruebas (`74` aprobadas, `3` omitidas por falta de privilegios de symlinks/junctions en Windows).
- **Node k6 offline (`REMEDIATION-09`):** `5/5` aprobadas (`test_beneficiary_api.mjs`). La suite actual de ese archivo, ampliada durante la preparación de las cargas locales, se ejecutó el 13/12/2026 con `30/30` aprobadas.
- **Frontend (Vitest, 13/12/2026, posterior a `TASK-68`):** `3049/3049` pruebas en `81` archivos (JSDOM) en la última ejecución completa registrada, ejecución local registrada fuera del repositorio sobre el código actual del frontend; no se suma a `TASK-68`. Durante el 13/12 se realizaron `17` ejecuciones completas: `13` finalizaron sin fallos y `4` registraron un fallo intermitente (`3048/3049`) relacionado con timeouts o esperas agotadas. Por tanto, el resultado final es satisfactorio, aunque persiste una variabilidad ocasional que debe considerarse en la evaluación de estabilidad.
- **Integración (`*IntegrationTest` / `*E2eTest`):** no incluida en `TASK-68`, que excluyó las `52` clases `*IntegrationTest.java` existentes entonces (requieren Docker). Las ejecuciones históricas posteriores, parciales, se detallan en §15.2.1.
- **E2E real de navegador:** **no implementada/verificada** (`PortalBeneficiarioE2E.test.tsx` utiliza JSDOM + `fetch` simulado).
- **Rendimiento runtime (`TASK-64K`, infraestructura desechable):** **`NO APTO` / no ejecutada**. Las pruebas locales de §15.3 no sustituyen esta tarea.

#### 15.2.1. Ejecuciones históricas de integración (informes Surefire, no incluidas en `TASK-68`)

El código actual contiene **54 clases concretas de integración**: 5 en `api-gateway`, 11 en `identity-service` (incluido 1 `*E2eTest`), 23 en `judicial-service` y 15 en `reports-service`, además de una clase base abstracta. Los informes Surefire locales (`services/*/target/surefire-reports/`, carpeta ignorada por Git y, por tanto, **no versionada**) registran ejecuciones **históricas** de esas clases, realizadas en días distintos. **No** constituyen una ejecución integral actual y **no** se suman a `TASK-68`. La fecha indicada es la de modificación de cada informe.

| Servicio | Fecha de los informes | Clases con ejecución exitosa / clases | Aprobadas · errores · omitidas | Uso real de Testcontainers | Antigüedad respecto al código actual |
|---|---|---|---|---|---|
| `api-gateway` | 02/12/2026 | 5 / 5 | 40 · 0 · 0 | **No**: backends simulados con `MockWebServer` | Posterior al último cambio del servicio |
| `identity-service` | 02/12 (9 clases) y 07/12 (2 clases) | 11 / 11 | 48 · 0 · 0 | **Sí** en 9 clases (PostgreSQL 16, incluido el E2E gateway–identity–judicial; 5 de ellas también con Redis 7, `redis:7-alpine`); no en 2 | Las 9 clases con Testcontainers son anteriores a cambios del 07/12 |
| `judicial-service` | 05/12, 06/12 y 07/12 | **7 / 23** | 56 · **8** · **39** | **Sí** en 6 de las 7 clases con éxito; las 8 con error y las 8 omitidas no encontraron Docker (05/12) | Solo 3 clases (07/12) son posteriores al último cambio de código |
| `reports-service` | 02/12/2026 | 15 / 15 | 146 · 0 · 0 | **Sí** (PostgreSQL 16; RabbitMQ 3 en 3 clases) | Posterior al último cambio del servicio, salvo `01-init-databases.sql`, modificado después |
| **Total** | 02–07/12 | **38 / 54** | 290 · 8 · 39 | | |

En consecuencia, **no puede afirmarse que todas las clases de integración se hayan ejecutado correctamente**: 16 clases de `judicial-service` (8 con error y 8 omitidas por falta de Docker) carecen de ejecución válida, y no existe una ejecución única y reciente del conjunto. Esta limitación se refiere al árbol local, que incluye código no publicado. Para el código publicado en el PR #1 (commit `285305a9b22ad153e534da66a2da082f32b8d4a2`), la CI del 14/12/2026 aprobó 1207 pruebas sin fallos, errores ni omisiones, de las cuales 356 pertenecen a suites de integración o E2E (283 en clases que declaran Testcontainers y 73 sin contenedores). Esos informes cubren las clases de prueba de ese commit, no las clases añadidas o modificadas solo en el árbol local, por lo que **no** acreditan la ejecución de todas las clases de integración del árbol local. La ejecución posterior a la fusión en `main` (run `49292353860`) falló, con causa no verificada; la posterior a la fusión del PR #2 (run `49308722143`) consta como aprobada (§15.4).

### 15.3. Pruebas de carga locales controladas con k6 (13 de diciembre de 2026)

> **Naturaleza de la evidencia:** medición **local** en un portátil (Windows, Docker Desktop), con los servicios del entorno local `compose.dev.yaml` (proyecto `scs-dev`, una instancia por servicio) en perfil `dev` (registro SQL y de seguridad en `DEBUG`). **No es una prueba de producción ni sustituye a `TASK-64K`**, que sigue **`NO APTO` / no ejecutada** en infraestructura desechable. Todas las VUs compartieron **un único token y un único beneficiario** y solo se consultaron **dos endpoints de lectura** (`GET /api/v1/mis-expedientes` y `GET /api/v1/mis-depositos`), sin detalle ni historial y con listas probablemente vacías o pequeñas. Cada VU espera 1 s entre iteraciones, por lo que **una VU no equivale a un usuario real**.

**Procedimiento:** k6 v2.4.0 con `performance/k6/load.js`, perfil de etapas `-e K6_SCS_STAGES=...` (límite fijo de 100 VUs en el script), smoke de calentamiento descartado antes de cada medición, muestreo continuo de CPU y memoria del equipo y de los contenedores, y vigilantes de parada (401/5xx, checks fallidos, umbrales k6, CPU del equipo ≥ 95 % sostenida, RAM libre < 0,5 GB; en 20 VUs además CPU de `judicial-service` > 300 % durante 3 s y p95 en vivo > 500 ms). Ningún vigilante se activó. Umbrales k6 en todas las pruebas: `p(95) < 3000 ms`, `http_req_failed < 1 %` y `functional_checks = 100 %`, todos cumplidos.

**Evolución de las pruebas:**

| Prueba | Perfil | VUs máx. | Tiempo a VUs máx. | Peticiones | Errores HTTP | Checks | p95 global | Observación |
|---|---|---|---|---|---|---|---|---|
| 5 VUs | Por defecto (1 → 2 → 5) | 5 | Sin meseta | 456 | 0 | 1.368/1.368 | 52,0 ms | Primera carga |
| 10 VUs | `20s:5,20s:10,90s:10,20s:0` | 10 | Meseta de 92 s | 2.292 | 0 | 6.876/6.876 | 47,1 ms | `gracefulRampDown` aplicado: 30 s (corregido después con `K6_SCS_STAGES`) |
| 15 VUs (rampa) | `20s:5,20s:10,90s:15,20s:0` | 15 | ≈ 2 s (sin meseta) | 2.762 | 0 | 8.286/8.286 | 38,9 ms | No válida como meseta: la etapa era una rampa 10 → 15 |
| **15 VUs (meseta)** | `20s:5,20s:10,20s:15,90s:15,20s:0` | 15 | **Meseta de 91 s** | 3.772 | **0** | 11.316/11.316 | 29,8 ms | Completada |
| **20 VUs (meseta)** | `20s:5,20s:10,20s:15,20s:20,90s:20,20s:0` | 20 | **Meseta de 91 s** | 5.394 | **0** | **16.182/16.182** | 34,3 ms | Completada |

**Resultados durante la meseta** (calculados sobre los datos crudos de k6, solo el intervalo con el máximo de VUs activo):

| Indicador | 15 VUs | 20 VUs |
|---|---|---|
| Intervalo de meseta | 21:38:59–21:40:29 (91 s) | 22:02:19–22:03:49 (91 s) |
| Peticiones en la meseta | **2.654** | **3.524** |
| Peticiones por segundo | **≈ 29,2** | **≈ 38,7** |
| p50 / p90 | 12,7 / 23,7 ms | 13,3 / 26,7 ms |
| **p95** | **29,4 ms** | **33,7 ms** |
| p99 / máximo | 45,1 / 175,4 ms | 48,2 / 106,8 ms |
| Errores HTTP (401, 4xx, 5xx) | 0 | 0 |
| CPU del equipo (máximo en toda la prueba) | 77 % | 82 % |
| RAM libre mínima del equipo (toda la prueba) | 1,40 GB | **1,37 GB** |

**Observaciones pendientes (no confirmadas):**
- **Ráfagas de CPU en `judicial-service`:** picos breves y aislados, siempre durante la subida de carga (en 20 VUs, una única lectura de **314,7 % durante ≈ 1 s** con 10 VUs, coincidente con 3 de 5.394 peticiones entre 115 y 176 ms y sin errores). En las mesetas, la mediana de CPU de `judicial-service` fue de ≈ 17 % con 15 VUs y de ≈ 20–23 % con 20 VUs, según el intervalo de muestreo (1 s o ≈ 4 s). La causa **no está confirmada**; la hipótesis principal es una pausa breve de la JVM (recolección de basura), que requiere instrumentación de la JVM para comprobarse.
- **Memoria de `identity-service`:** crecimiento observado entre sesiones de prueba (≈ 640 MiB a las 20:48 y 889–893 MiB a las 22:02), coincidente con la generación de nuevos tokens. Sin estudiar; no se interpreta como fuga confirmada.

**Lo que esta evidencia permite y no permite afirmar:** en las condiciones descritas, el sistema atendió **20 VUs (≈ 38,7 peticiones de lectura por segundo) durante 91 s sin errores** y con p95 de 33,7 ms. **No** demuestra capacidad para 20 usuarios reales en todos los flujos, ni para 100, 1.000, 15.000 o 20.000 usuarios, ni el comportamiento en un entorno productivo. Los informes completos y los datos crudos se conservan fuera del repositorio (`%TEMP%\scs-k6\resultados\`).

### 15.4. Resultados de CI en GitHub Actions sobre el código publicado (14 de diciembre de 2026)

> **Naturaleza de la evidencia:** ejecución del workflow `CI` para el PR #1 (rama `task-62e-sanitized`, run `49290341483`, commit `285305a9b22ad153e534da66a2da082f32b8d4a2`), fusionado después en `main`. Las cifras proceden de los informes Surefire y JUnit de los cinco artefactos `test-reports-*`, cuyo tamaño y SHA-256 coinciden con los publicados por la API de GitHub; **no** se deducen del estado de los jobs. Corresponden al código publicado, no al árbol local.

| Componente | Artefacto (intento) | Ejecutadas | Aprobadas | Fallos | Errores | Omitidas |
|---|---|---|---|---|---|---|
| `api-gateway` | `test-reports-api-gateway` (1) | `67` | `67` | `0` | `0` | `0` |
| `identity-service` | `test-reports-identity-service` (1) | `350` | `350` | `0` | `0` | `0` |
| `judicial-service` | `test-reports-judicial-service` (1) | `393` | `393` | `0` | `0` | `0` |
| `reports-service` | `test-reports-reports-service` (2) | `277` | `277` | `0` | `0` | `0` |
| Frontend (Vitest, `21` archivos) | `test-reports-frontend` (1) | `120` | `120` | `0` | `0` | `0` |
| **Total** | | **`1207`** | **`1207`** | **`0`** | **`0`** | **`0`** |

- **Backend:** `1087` pruebas. **Frontend:** `120` pruebas, correspondientes a los `21` archivos de prueba publicados.
- Integración y E2E de servicios: 356 pruebas en suites de integración o E2E de servicios (47 de ellas en suites E2E de servicios). Por uso de contenedores, 283 están en clases que declaran Testcontainers (23 en identity-service, 114 en judicial-service y 146 en reports-service) y 73 en clases sin contenedores (40 de api-gateway con backends simulados, 25 de identity-service y 8 de judicial-service).
- **Contenedores:** los informes de `reports-service` identifican PostgreSQL 16 y RabbitMQ 3. En `identity-service` y `judicial-service` los informes **no** demuestran el uso efectivo de contenedores: solo consta que esas clases, que declaran Testcontainers en el código, se ejecutaron y aprobaron sin omisiones.
- **Clases sin informe:** solo `JwtTestHelper` (`api-gateway`) y `AbstractPostgreSqlIntegrationTest` (`reports-service`), que no contienen pruebas.
- **Intentos:** el job de `reports-service` falló en el intento 1 antes de ejecutar pruebas y se aprobó al reejecutarlo (intento 2). Los otros cuatro se aprobaron en el intento 1.

#### 15.4.1. CI de `main` tras la fusión del PR #2 (run `49308722143`)

> **Naturaleza de la evidencia:** ejecución del workflow `CI` por `push` a `main` sobre el merge commit `225c51c25017af9c99143142b3697f341d1f197c` (fusión del PR #2), intento 1, con los 5 jobs aprobados. Las cifras proceden de los informes de sus cinco artefactos `test-reports-*`, cuyo tamaño y SHA-256 coinciden exactamente con los publicados por la API de GitHub. El código de servicios y frontend de ese commit es el mismo que el del PR #1, porque los PR #1 y #2 solo modificaron documentación.

| Componente | Ejecutadas | Aprobadas | Fallos | Errores | Omitidas |
|---|---|---|---|---|---|
| `api-gateway` | `67` | `67` | `0` | `0` | `0` |
| `identity-service` | `350` | `350` | `0` | `0` | `0` |
| `judicial-service` | `393` | `393` | `0` | `0` | `0` |
| `reports-service` | `277` | `277` | `0` | `0` | `0` |
| Frontend (Vitest, `21` archivos) | `120` | `120` | `0` | `0` | `0` |
| **Total** | **`1207`** | **`1207`** | **`0`** | **`0`** | **`0`** |

- **Backend:** `1087` pruebas. **Frontend:** `120` pruebas. Integración y E2E de servicios: `356` (`47` E2E de servicios; `283` en clases que declaran Testcontainers y `73` sin contenedores), con la misma precisión sobre contenedores que en el run del PR #1.
- **Comparación con el run `49290341483`:** ambos runs presentan el mismo conjunto de suites y el mismo número de pruebas en cada suite (`1207`, todas aprobadas).
- **Antecedente:** la ejecución sobre `main` tras la fusión del PR #1 (run `49292353860`) **falló** en `api-gateway` y `judicial-service` durante «Build and test», sin generar informes de pruebas; su causa **no está verificada**. La ejecución posterior, run `49308722143`, sí consta como aprobada.
- No se atribuyen cifras a la CI del PR #2 (run `49307583326`), cuyos informes no se han analizado.

**Limitaciones:**

1. **CI de `main`:** tras la fusión del PR #1 (run `49292353860`) falló, con causa no verificada; tras la fusión del PR #2 (run `49308722143`) consta como aprobada, con `1207` pruebas verificadas en sus informes.
2. Las `3049` pruebas Vitest locales (§15.2) corresponden al árbol local con cambios no publicados y **no** se atribuyen a `main`.
3. No existe evidencia de cobertura de código.
4. `PortalBeneficiarioE2E.test.tsx` (`2` pruebas) utiliza JSDOM y **no** constituye una prueba E2E en navegador real.
5. Los artefactos de los runs `49290341483` y `49308722143` caducan en GitHub el 28/12/2026.

---

## 16. Infraestructura, despliegue y CI/CD

- **Despliegue local:** definido en [compose.yaml](../compose.yaml) (`postgres:16-alpine`, `redis:7-alpine`, `rabbitmq:3-management-alpine`) y [Dockerfile.backend](../Dockerfile.backend) (usuario `10001:10001`).
- **Despliegue productivo:** **no implementado**.
- **Dominio, DNS y CDN:** **no implementados** (ver §6.2). Como diseño posible, **no implementado**, la SPA estática podría servirse desde una CDN y la API publicarse tras el gateway en un subdominio con TLS gestionado.
- **CI (`.github/workflows/ci.yml`):** workflow configurado para `pull_request` y `push` en `main` (`backend` matrix con `./mvnw verify` + `docker build`; `frontend` con `npm ci`, `lint`, `test`, `build`, `docker build` sin publicar imágenes). La CI del PR #1 (run `49290341483`, commit `285305a9b22ad153e534da66a2da082f32b8d4a2`, rama `task-62e-sanitized`) finalizó con los 5 jobs aprobados, el de `reports-service` tras reejecutarse (§15.4). La ejecución posterior a la fusión del PR #1 en `main` (run `49292353860`) falló en `api-gateway` y `judicial-service` durante «Build and test», con causa no verificada. La ejecución posterior a la fusión del PR #2 (run `49308722143`, commit `225c51c25017af9c99143142b3697f341d1f197c`) finalizó con los 5 jobs aprobados y `1207` pruebas verificadas en sus informes (§15.4.1); por tanto, la CI de `main` consta como aprobada tras esa fusión.
- **CD (despliegue continuo):** **no implementado**. El workflow construye las imágenes Docker sin publicarlas en ningún registro y no despliega en ningún entorno; por tanto, el proyecto dispone de **CI configurada**, no de CI/CD completo.
- **Infraestructura desechable k6 (`TASK-64J`):** planificada y evaluada económicamente ([infrastructure-readiness-01.md](./k6/infrastructure-readiness-01.md), [infrastructure-cost-remediation-01.md](./k6/infrastructure-cost-remediation-01.md)), con aprovisionamiento pausado.

---

## 17. Escalabilidad, rendimiento y observabilidad

- **Escalabilidad del frontend y del backend (diseño, no probada):** SPA estática servida por Nginx; Gateway y servicios sin estado de sesión HTTP (JWT RS256); bloqueos de fuerza bruta externalizados en Redis; `OutboxPublisherService` con `FOR UPDATE SKIP LOCKED` y *fencing tokens*, y *leases* en `reports-service`, que permiten coordinar varias instancias. **No** se han desplegado réplicas ni balanceador, y las cargas de §15.3 usaron una única instancia por servicio: **no existe medición de escalado horizontal**.
- **Escalabilidad de la base de datos (diseño, no probada):** una base lógica por servicio con roles separados, `62` sentencias `CREATE INDEX` en las migraciones Flyway y tabla `inbox_recepcion_amqp` particionada en `reports-service`. Se usa una única instancia PostgreSQL, sin réplicas de lectura ni pruebas de carga específicas sobre la base de datos.
- **Caché Redis:** Redis está implementado **únicamente** en `identity-service` para fuerza bruta y rate-limiting; **Cache-Aside no está implementado**.
- **Rendimiento:** scripts k6 y launcher *fail-closed* listos offline. Existe evidencia **local y acotada** (§15.3): 20 VUs con meseta de 91 s, ≈ 38,7 peticiones de lectura por segundo, p95 de 33,7 ms y 0 errores HTTP. **No** existe validación de rendimiento en infraestructura representativa (`TASK-64K` `NO APTO`) ni puede extrapolarse a un número de usuarios reales.
- **Observabilidad:** `/actuator/health` habilitado en los 4 servicios; `/actuator/prometheus` expuesto en `identity-service` y `judicial-service` (`OutboxMetrics`), ausente en Gateway y Reports; **no** existe stack Prometheus/Grafana/Loki ni OpenTelemetry desplegado.

---

## 18. Limitaciones y riesgos

1. Integración incompleta en el árbol local (con código no publicado): no existe una ejecución única y reciente de sus 54 clases de integración; en `judicial-service`, 16 de 23 clases carecen de ejecución válida (8 errores y 8 omitidas por falta de Docker, 05/12/2026; §15.2.1). `TASK-64K` no ejecutada. Para el código publicado, véase §15.4.
2. Error de loopback en `RestClientIdentityUserClientTest` dentro del sandbox Windows.
3. Ausencia de pruebas E2E reales en navegador (Playwright/Cypress).
4. Observabilidad incompleta (sin Grafana/Loki/Prometheus desplegados ni trazas OTel).
5. `notifications_db` aprovisionada sin `notifications-service`.
6. Pruebas de carga solo locales (perfil `dev`, un token y un beneficiario, dos endpoints de lectura, mesetas de 91 s): no representan usuarios reales, otros flujos ni producción.
7. Observaciones abiertas de las cargas locales: ráfagas aisladas de CPU en `judicial-service` y crecimiento de memoria de `identity-service` entre sesiones, ambas sin causa confirmada.
8. Sin despliegue continuo (CD), despliegue productivo, dominio, DNS ni CDN.
9. Escalabilidad horizontal y de base de datos solo diseñada: sin réplicas, balanceador ni mediciones de escalado.
10. Módulo de constancias oficiales solo diseñado (documento de partida, §4): no implementado; únicamente existe el permiso `CONSTANCIA_SOLICITAR`, sin endpoints ni interfaz.
11. CI de `main` tras la fusión del PR #1 (run `49292353860`) fallida en dos jobs, con causa no verificada, aunque la ejecución posterior a la fusión del PR #2 (run `49308722143`) consta como aprobada; sin informe de cobertura de código.

---

## 19. Conclusiones

El proyecto **SCS** alcanza una base arquitectónica y de código sólida, verificable y coherente entre sus cuatro microservicios, bases de datos aisladas, seguridad RS256/RBAC/cuatro ojos y frontend React. Las **903/904** pruebas offline ejecutadas en `TASK-68` (01/12/2026; junto con `74/77` Python y `5/5` Node k6 offline) respaldan la calidad del núcleo lógico, manteniendo trazabilidad y transparencia técnica total respecto a los componentes pendientes de infraestructura o no implementados. Las pruebas de carga locales con k6 (20 VUs en meseta de 91 s sin errores HTTP) aportan una primera evidencia de comportamiento bajo carga, limitada a un entorno local y a dos consultas de lectura.

---

## 20. Trabajo futuro

1. Ejecutar en un único ciclo, con Docker/CI y sin restricción loopback, las 54 clases de integración actuales, empezando por las 16 de `judicial-service` sin ejecución válida.
2. Completar el aprovisionamiento desechable de [infrastructure-readiness-01.md](./k6/infrastructure-readiness-01.md) para habilitar `TASK-64K`.
3. Implementar pruebas E2E reales con Playwright, desplegar Prometheus + Grafana + Loki + OpenTelemetry y evaluar Cache-Aside en Redis para lecturas frecuentes.
4. Confirmar con instrumentación de la JVM (registro de GC/JIT) la causa de las ráfagas de CPU de `judicial-service` y estudiar el crecimiento de memoria de `identity-service`.
5. Repetir las pruebas de carga con datos y usuarios representativos (varios beneficiarios y tokens, más flujos), mesetas más largas y en infraestructura no compartida.
6. Determinar la causa del fallo del run `49292353860` en `main`, ya seguido de una ejecución aprobada tras la fusión del PR #2 (run `49308722143`), e incorporar medición de cobertura de código.

---

## 21. Referencias y anexos técnicos

- [01-arquitectura-sistema-y-sdd.md](./architecture/01-arquitectura-sistema-y-sdd.md)
- [02-contratos-servicios-y-eventos.md](./architecture/02-contratos-servicios-y-eventos.md)
- [03-seguridad-rbac-escalabilidad-observabilidad.md](./architecture/03-seguridad-rbac-escalabilidad-observabilidad.md)
- [ADR-015 — Reportes PDF informativos](./decisiones/ADR-015-generacion-reportes-depositos-judicial-service.md)
- [ADR-016 — Identificador sintético k6](./architecture/decisions/ADR-016-identificador-sintetico-beneficiario-k6.md)
- [infrastructure-readiness-01.md](./k6/infrastructure-readiness-01.md) e [infrastructure-cost-remediation-01.md](./k6/infrastructure-cost-remediation-01.md)
- [ci.yml](../.github/workflows/ci.yml) y [compose.yaml](../compose.yaml)
