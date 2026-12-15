# 02 — Contratos de Servicios y Eventos

**Base verificada:** rama `main`, commit `9227e35` (tras la fusión de M1/PR #4 y M2/PR #5); el contenido descrito no cambia en `cf860d8` (PR #6, solo scripts k6).  
**Naturaleza:** documento consolidado *as-built* a partir del código implementado; la trazabilidad con los requisitos originales está en [04 — Trazabilidad](./04-trazabilidad-requisitos.md).  
**Nota de alcance:** Todos los contratos listados provienen directamente de `services/api-gateway/src/main/resources/application.yml`, controladores Java, `JudicialEventEnvelope.java`, `JudicialEventRouting.java`, `RabbitMqConfig.java` y `reports-service/src/main/resources/application.yml`.

---

## 1. Rutas públicas y enrutamiento en API Gateway (`:8080`)

| Ruta en Gateway | Destino | Acceso en Gateway (`SecurityConfig.java`) |
|---|---|---|
| `GET /.well-known/jwks.json` | `identity-service` (`:8081`) | `permitAll()` |
| `/api/v1/auth/login`, `/refresh`, `/password-recovery/request`, `/password-recovery/confirm` | `identity-service` (`:8081`) | `permitAll()` |
| `/api/v1/auth/logout`, `/change-password` | `identity-service` (`:8081`) | `authenticated()` |
| `/api/v1/roles/**`, `/api/v1/permissions/**`, `/api/v1/users/**`, `/api/v1/audit/**` | `identity-service` (`:8081`) | `authenticated()` |
| `/api/v1/expedientes/**`, `/api/v1/depositos/**`, `/api/v1/beneficiarios/**`, `/api/v1/asociaciones/**`, `/api/v1/solicitudes-cambio/**` | `judicial-service` (`:8082`) | `authenticated()` |
| `/api/v1/mis-expedientes/**`, `/api/v1/mis-depositos/**` | `judicial-service` (`:8082`) | `authenticated()` |
| `/api/v1/reports/**` | `reports-service` (`:8083`) | `authenticated()` |
| `GET /actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` | Propio Gateway | `permitAll()` |
| `OPTIONS /**` | Propio Gateway | `permitAll()` (CORS) |

> **Rutas internas de Actuator:** los endpoints `/actuator/prometheus` (habilitados en `identity-service` y `judicial-service`) no tienen ruta pública en `api-gateway/application.yml`. Desde M2 (PR #5), en ambos servicios solo `GET /actuator/health` es anónimo; `/actuator`, `/actuator/info`, `/actuator/prometheus` y el resto de `/actuator/**` exigen `ROLE_ADMINISTRADOR` (ver [03 §5](./03-seguridad-rbac-escalabilidad-observabilidad.md)).
>
> **Perfil `k6` (solo en el árbol local, no publicado en `main`):** `K6BeneficiarioSinteticoController` en `judicial-service`, la activación bajo `@Profile("k6")` y las guardas `K6JudicialEnvironmentGuard` y `K6EnvironmentGuard` existen únicamente en el árbol local. **No** forman parte del código publicado en `main` ni constituyen una capacidad desplegada; su diseño se documenta en [ADR-016](./decisions/ADR-016-identificador-sintetico-beneficiario-k6.md).

---

## 2. Contratos REST por servicio

### 2.1. `identity-service` (`:8081`)

| Método y ruta | Autorización (`@PreAuthorize` / Seguridad) | Descripción |
|---|---|---|
| `GET /.well-known/jwks.json` | Público | Expone clave pública RSA (JWK Set) para validar JWT RS256. |
| `POST /api/v1/auth/login` | Público | Autentica usuario (`username`/`password`), emite `TokenResponse` (access + refresh). Protegido por Redis contra fuerza bruta (`429`/`423`). |
| `POST /api/v1/auth/refresh` | Público | Rota *refresh token* y detecta reutilización comprometida (`TokenCompromisedException`). |
| `POST /api/v1/auth/logout` | Autenticado | Revoca sesión / *refresh token*. |
| `POST /api/v1/auth/password-recovery/request` | Público | Solicita token efímero (`15 min`), limitado por IP/cuenta en Redis (`request-max-per-ip: 5`). |
| `POST /api/v1/auth/password-recovery/confirm` | Público | Confirma restablecimiento con token efímero. |
| `POST /api/v1/auth/change-password` | `isAuthenticated()` | Cambio de contraseña autenticado. |
| `GET /api/v1/roles`, `GET /api/v1/permissions` | `hasRole('ADMINISTRADOR')` | Catálogo de roles y permisos. |
| `POST /api/v1/users` | `hasAuthority('USUARIO_CREAR') or hasRole('ADMINISTRADOR')` | Crea usuario (`CreateUserRequest`, `201 Created`). |
| `GET /api/v1/users`, `GET /api/v1/users/{id}` | `hasRole('ADMINISTRADOR')` | Lista usuarios paginados (`Pageable` default `20`) o consulta usuario por UUID. |
| `GET /api/v1/users/{id}/beneficiary-eligibility` | `hasAuthority('BENEFICIARIO_VINCULAR_USUARIO')` | Verifica elegibilidad de un usuario para vinculación como beneficiario. |
| `PUT /api/v1/users/{id}`, `PATCH /api/v1/users/{id}/status` | `hasAuthority('USUARIO_MODIFICAR') or hasRole('ADMINISTRADOR')` | Actualiza datos del usuario o su estado (`UpdateUserRequest` / `UpdateUserStatusRequest`). |
| `PUT /api/v1/users/{id}/roles` | `hasRole('ADMINISTRADOR')` | Asigna roles al usuario (`AssignRolesRequest`). |
| `GET /api/v1/audit/events` | `hasAuthority('AUDITORIA_IDENTITY_CONSULTAR')` | Consulta paginada de auditoría inmutable IAM (`V7`/`V8`). |

### 2.2. `judicial-service` (`:8082`)

| Controlador y ruta base | Endpoints principales | Autorización | Notas / Códigos relevantes |
|---|---|---|---|
| `ExpedienteController` (`/api/v1/expedientes`) | `POST /`, `PUT /{id}`, `GET /{id}`, `GET /numero/{numero}` | `POST /` y `PUT /{id}`: `hasAuthority('DEPOSITO_REGISTRAR')`; `GET /{id}` y `GET /numero/{numero}`: `hasAuthority('EXPEDIENTE_CONSULTAR')` | `200`, `201`, `400`, `403`, `404`, `409`. |
| `DepositoController` (`/api/v1/depositos`) | `POST /`, `GET /{id}`, `GET /{id}/version-vigente`, `GET /{id}/versiones`, `POST /{id}/versiones` | `POST /` y `POST /{id}/versiones`: `hasAuthority('DEPOSITO_REGISTRAR')`; `GET /{id}`, `GET /{id}/version-vigente` y `GET /{id}/versiones`: `hasAnyAuthority('DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR')` | `POST /{id}/versiones` está retirado definitivamente (`410 Gone`, `ProblemDetail`, redirige a `/api/v1/solicitudes-cambio`); `POST /` emite eventos Outbox. |
| `BeneficiarioController` (`/api/v1/beneficiarios`) | `POST /`, `GET /{id}`, `PUT /{id}/vinculacion-usuario`, `POST /{id}/vinculacion-usuario/corregir`, `POST /{id}/vinculacion-usuario/desvincular` | `DEPOSITO_REGISTRAR`, `DEPOSITO_VALIDAR`, `BENEFICIARIO_VINCULAR_USUARIO` | Validación productiva de DNI `\d{8}`. El endpoint sintético del perfil `k6` descrito en `ADR-016` **no está publicado en `main`**. |
| `AsociacionController` (`/api/v1/asociaciones`) | `POST /`, `POST /{id}/desvincular`, `POST /{id}/solicitudes-revocacion`, `POST .../{idSol}/subsanar`, `POST /{id}/revocar`, `GET /{id}`, `GET /expediente/{id}`, `GET /historial` | `DEPOSITO_REGISTRAR`, `ASOCIACION_REVOCAR_SOLICITAR`, `ASOCIACION_CONSULTAR` | Flujo de revocación sujeto a cuatro ojos. |
| `SolicitudCambioController` (`/api/v1/solicitudes-cambio`) | `POST /`, `GET /pendientes`, `GET /{id}`, `GET /{id}/actuaciones`, `POST /{id}/aprobar`, `POST /{id}/observar`, `POST /{id}/rechazar`, `POST /{id}/subsanar` | `DEPOSITO_REGISTRAR` / `ASOCIACION_REVOCAR_SOLICITAR` (registro); `DEPOSITO_VALIDAR` / `ASOCIACION_REVOCAR_VALIDAR` (bandeja y decisión) | `GET /pendientes` recibe `page` (`>=0`), `size` (`1..100`, default `20`) y `tipoCambio` opcional; devuelve `PageResponse<SolicitudCambioResponse>` (`403` si solicita `tipoCambio` sin autoridad). |
| `MisConsultasBeneficiarioController` (`/api/v1`) | `GET /mis-expedientes`, `GET /mis-expedientes/{id}`, `GET /mis-depositos`, `GET /mis-depositos/{id}`, `GET /mis-depositos/{id}/historial` | `hasRole('BENEFICIARIO')` + `BENEFICIARIO_EXPEDIENTE_CONSULTAR` / `BENEFICIARIO_DEPOSITO_CONSULTAR` | Aislamiento estricto por identidad del usuario autenticado en el JWT. |
| `MisDepositosReporteController` (`/api/v1`) | `GET /mis-depositos/reporte-pdf`, `GET /mis-expedientes/{id}/reporte-pdf` | `hasRole('BENEFICIARIO')` + (`BENEFICIARIO_*_CONSULTAR` o `REPORTE_PROPIO_CONSULTAR`) | Genera PDF **informativo** con registro en `auditoria_reporte_descarga` (`ADR-015`). |

### 2.3. `reports-service` (`:8083`)

| Endpoint (`ExpedienteReportController`, `/api/v1/reports`) | Autorización | Respuesta / Uso |
|---|---|---|
| `GET /api/v1/reports/expedientes/{expedienteId}/trazabilidad` | `hasAuthority('REPORTE_CONSULTAR')` | Trazabilidad proyectada del expediente. |
| `GET /api/v1/reports/expedientes/{expedienteId}/resumen` | `hasAuthority('REPORTE_CONSULTAR')` | Resumen proyectado del expediente. |
| `GET /api/v1/reports/events/{eventId}/status` | `hasRole('ADMINISTRADOR')` | Estado de procesamiento/ingesta del evento (`EventStatusResponseDto`, `404` si no existe). |
| `GET /api/v1/reports/anomalies/metrics` | `hasRole('ADMINISTRADOR')` | Métricas de anomalías y colisiones causales detectadas. |

> **Errores estándar:** `api-gateway` y los servicios devuelven respuestas JSON sanitizadas (`401 Unauthorized`, `403 Forbidden`, `400 Bad Request` / `422` validación, `404 Not Found`, `409 Conflict` con `ProblemDetails` o `GlobalExceptionHandler`, sin exponer *stack traces*).

---

## 3. Contratos de eventos RabbitMQ y Transactional Outbox

### 3.1. Sobre canónico (`JudicialEventEnvelope.java`)

| Campo JSON | Tipo | Descripción |
|---|---|---|
| `eventId` | `UUID` | Identificador único e inmutable de la fila `outbox_event`. |
| `eventType` | `String` | Tipo de evento de dominio. |
| `eventVersion` | `String` | Versión dinámica leída desde `outbox_event` (`1.0` / `2.0`). |
| `occurredAt` | `Instant` | Marca temporal de origen persistida en el outbox. |
| `aggregateType` | `String` | Tipo de agregado (`EXPEDIENTE`, `DEPOSITO`, `SOLICITUD_CAMBIO`, según evento). |
| `aggregateId` | `String` | Identificador del agregado. |
| `aggregateVersion` | `long` | Versión monotónica del agregado (`>= 1`). |
| `correlationId` | `UUID` | Identificador de correlación propagado. |
| `payload` | `JsonNode` | Carga útil JSON del evento. |

### 3.2. Topología RabbitMQ (`JudicialEventRouting.java` y `RabbitMqConfig.java`)

- **Exchange principal:** `scs.judicial.events` (`TopicExchange`, durable).

| Dominio | Routing keys emitidas | Cola durable | Pattern binding | DLX (`Direct`) y DLQ |
|---|---|---|---|---|
| **Depósitos** | `judicial.deposito.registrado` (`DEPOSITO_REGISTRADO`), `judicial.deposito.versionado` (`DEPOSITO_VERSIONADO`) | `scs.judicial.deposito-eventos.queue` | `judicial.deposito.#` | `scs.judicial.deposito.dlx` -> `scs.judicial.deposito-eventos.dlq` (`judicial.deposito.dlq`) |
| **Solicitudes** | `judicial.solicitud.aprobada` (`SOLICITUD_APROBADA`) | `scs.judicial.solicitud-eventos.queue` | `judicial.solicitud.#` | `scs.judicial.solicitud.dlx` -> `scs.judicial.solicitud-eventos.dlq` (`judicial.solicitud.dlq`) |
| **Expedientes** | `judicial.expediente.registrado` (`EXPEDIENTE_REGISTRADO`), `judicial.expediente.actualizado` (`EXPEDIENTE_ACTUALIZADO`) | `scs.judicial.expediente-eventos.queue` | `judicial.expediente.#` | `scs.judicial.expediente.dlx` -> `scs.judicial.expediente-eventos.dlq` (`judicial.expediente.dlq`) |

### 3.3. Garantías reales de entrega, idempotencia y errores
- **Garantía de publicación (`OutboxPublisherService.java`):** entrega ***at-least-once*** (NO *exactly-once*). Usa reserva atómica `FOR UPDATE SKIP LOCKED`, *fencing token* por reserva, `Publisher Confirms` correlacionados, `Publisher Returns` con `mandatory=true`, y reintentos con *Full Jitter* (techo de `5` reintentos).
- **Garantía de consumo (`reports-service`):** `ExpedienteEventoConsumer` está configurado con `autoStartup = "${app.rabbitmq.listener.enabled:false}"` (desactivado por defecto en la configuración base; requiere activación explícita por entorno y validación runtime para iniciar el consumo). Cuando está activo, delega en `InboxEventProcessor` y `EventIngestionService`, que aplican:
  1. Adquisición de *lease* con *fencing token* monotónico (`LeaseFencingRepository`).
  2. Canonización RFC 8785 (`Rfc8785Canonicalizer`) y deduplicación por `event_id` distinguiendo duplicado exacto vs. colisión de identidad o colisión causal.
  3. Persistencia de anomalías en transacción independiente `REQUIRES_NEW` (`AnomalyPersistenceService`) y soporte de recuperación/DLQ (`InboxSweeperService`, `DlqOutboxPublisher`).
- **Límites:** los consumidores internos `DepositoEventoConsumer` y `SolicitudEventoConsumer` en `judicial-service` operan con `IdempotentConsumerService` sobre `mensaje_consumido`. Cualquier contrato OpenAPI/AsyncAPI estático externo **NO está generado** en el repositorio (`NO DOCUMENTADO` como especificación YAML/JSON formal aparte).
