# Presentación Académica de Sustentación — Sistema Web SCS (CSJ Ayacucho)

> **Proyecto:** Sistema Web de Consulta y Seguimiento de Depósitos Judiciales (**SCS**)  
> **Entidad de referencia:** Corte Superior de Justicia de Ayacucho (CSJ Ayacucho)  
> **Base técnica verificada:** [informe-final-proyecto.md](./informe-final-proyecto.md) · Rama `task-62e-sanitized` · HEAD `012ecdddd623f2a511e5c7eebaae3a0862833028`  
> **Duración estimada:** 14 min 00 s (rango objetivo: 12–15 min)  
> **Identidad visual recomendada:** Carmesí institucional (`#8b1d24`), pizarra (`#2b303a`), marfil (`#fcfbfa`) y arena (`#f4f1ea`), coherente con `frontend/src/styles/variables.css`.

---

## Guía de uso y convenciones de estado

En toda la presentación se distingue explícitamente el estado real de cada capacidad:
- **Implementado:** código y configuración presentes en `TASK-62K-rewrite`.
- **Verificado:** validado mediante pruebas automatizadas reproducibles (`TASK-68` del 01/12/2026 y pruebas offline `k6`).
- **Medido (local):** ejecutado en un entorno local controlado (cargas k6 del 13/12/2026); sin valor de capacidad productiva.
- **Histórico parcial:** ejecuciones locales anteriores registradas en informes Surefire no versionados; no se suman a `TASK-68`.
- **Diseñado/Documentado:** especificado en SDD/ADR/planes, sin ejecución en entorno runtime.
- **Pendiente / No implementado:** fuera de alcance actual o bloqueado por infraestructura externa.

---

## Diapositiva 1 — Portada

**Tiempo estimado:** 0:30

### Contenido visual
- **Título:** Sistema Web de Consulta y Seguimiento de Depósitos Judiciales (**SCS**)
- **Subtítulo:** Arquitectura distribuida segura y auditable para la Corte Superior de Justicia de Ayacucho
- **Clasificación:** Proyecto de desarrollo tecnológico de software · Naturaleza aplicada · Ingeniería de Software
- **Alcance de entrega:** Análisis, diseño, desarrollo, integración y validación de software con evidencias y limitaciones documentadas
- **Metadatos:**
  - Arquitectura de Software · Sustentación Final de Proyecto
  - Stack base: Java 21 · Spring Boot 3.3.6 · PostgreSQL 16 · Redis 7 · RabbitMQ 3 · React 19
  - Fecha: Diciembre de 2026

> **Notas del expositor:**  
> Presentar el título del proyecto y contextualizar que el trabajo aborda el diseño, implementación y verificación offline de una plataforma distribuida para el seguimiento de depósitos judiciales, manteniendo rigor sobre lo implementado, lo verificado y lo pendiente.

---

## Diapositiva 2 — Contexto institucional

**Tiempo estimado:** 0:45

### Contenido visual
- **Entidad de referencia:** Corte Superior de Justicia de Ayacucho (CSJ Ayacucho).
- **Actores del dominio:**
  - **Beneficiario (`BENEFICIARIO`):** consulta sus expedientes, depósitos vinculados, historial y reportes informativos.
  - **Personal Judicial (`PERSONAL_JUDICIAL`):** registra expedientes, depósitos, beneficiarios, asociaciones y solicitudes de cambio.
  - **Personal Validador (`PERSONAL_VALIDADOR`):** revisa y aprueba/rechaza/observa solicitudes en bandeja de control dual.
  - **Administrador (`ADMINISTRADOR`):** gestiona usuarios, roles, permisos y auditoría del sistema.
- **Naturaleza del dominio:** datos sensibles, exigencia de trazabilidad inmutable y segregación estricta de funciones.

> **Notas del expositor:**  
> Explicar brevemente quiénes operan el sistema y por qué el manejo de depósitos judiciales exige separación de responsabilidades entre quien registra y quien valida, así como aislamiento respecto a la identidad del ciudadano beneficiario.

---

## Diapositiva 3 — Problema identificado

**Tiempo estimado:** 0:50

### Contenido visual
- **Problemática que aborda el proyecto:**
  - Ausencia de un portal unificado y auditable para consulta oportuna del beneficiario.
  - Riesgo de modificaciones unilaterales sin doble control sobre depósitos o asociaciones.
  - Acoplamiento entre credenciales de usuario e información judicial sensible.
  - Falta de trazabilidad estructurada entre cambios de estado y consultas posteriores.

```mermaid
flowchart LR
    P1["Consulta manual / fragmentada"] --> R1["Desactualización y opacidad"]
    P2["Cambios sin doble control"] --> R2["Riesgo operativo y de integridad"]
    P3["Identidad y dominio acoplados"] --> R3["Menor aislamiento de seguridad"]
```

> **Notas del expositor:**  
> Conectar el problema operativo original con tres riesgos concretos de ingeniería: opacidad hacia el beneficiario, ausencia de control dual (cuatro ojos) y acoplamiento de datos. Los requisitos y el diseño de partida están en [Documento_Original_v0.docx](./Documento_Original_v0.docx): es una especificación académica de requisitos y diseño, no un documento oficial ni evidencia de implementación, e incluye componentes no implementados (notificaciones, constancias oficiales, DNS/CDN, observabilidad, CD).

---

## Diapositiva 4 — Justificación

**Tiempo estimado:** 0:45

### Contenido visual
| Pilar | Mecanismo aplicado | Valor técnico e institucional |
|---|---|---|
| **Seguridad y control dual** | JWT RS256 + JWKS + RBAC + **cuatro ojos** | Ningún operador puede autoaprobar cambios ni revocaciones |
| **Aislamiento de datos** | `identity_db`, `judicial_db`, `reports_db` separadas | Contención de fallos y mínimo privilegio por servicio |
| **Desacoplamiento asíncrono** | Outbox transaccional + RabbitMQ + Inbox | Trazabilidad de eventos sin acoplar transacciones |
| **Transparencia controlada** | Portal del beneficiario + PDF **informativo** | Consulta directa sin sustituir certificados ni órdenes de cobro |

> **Notas del expositor:**  
> Recalcar que la solución no busca solo "digitalizar pantallas", sino garantizar propiedades arquitectónicas verificables: segregación de funciones, aislamiento de datos y trazabilidad auditable.

---

## Diapositiva 5 — Objetivos y alcance

**Tiempo estimado:** 0:50

### Contenido visual
- **Objetivo general:** Diseñar e implementar un sistema web distribuido, seguro y auditable para la consulta y seguimiento de depósitos judiciales (CSJ Ayacucho).
- **Implementado vs. Exclusiones explícitas:**

| En alcance (**Implementado**) | Fuera de alcance (**No implementado**) |
|---|---|
| 4 servicios Spring Boot + SPA React 19 | Integración con **SIJ** o **Banco de la Nación** |
| Autenticación RS256, rotación *refresh*, bloqueo Redis | Microservicio `notifications-service` (solo `notifications_db` en init SQL) |
| Dominio judicial completo + regla de cuatro ojos | Despliegue productivo o stack Grafana/Loki/OTel |
| Reportes PDF **informativos** (`ADR-015`) | Validez de certificado oficial o autorización de cobro |
|  | Módulo de constancias oficiales (diseñado, no implementado) |

> **Notas del expositor:**  
> Dejar clara desde el inicio la frontera real del proyecto: no existe conexión con el SIJ ni con el Banco de la Nación, el módulo de constancias oficiales está solo diseñado y los reportes PDF son estrictamente informativos.

---

## Diapositiva 6 — Solución propuesta

**Tiempo estimado:** 0:50

### Contenido visual
- **Enfoque:** Plataforma web desacoplada con **API Gateway** único, tres microservicios de negocio/soporte y una **SPA React 19**.
- **Capacidades clave entregadas:**
  1. **`api-gateway` (`:8080`):** validación JWT perimetral, saneamiento de cabeceras confiables y `X-Correlation-Id`.
  2. **`identity-service` (`:8081`):** emisión RS256 (`900s`), *refresh* (`7d`), JWKS, RBAC y protección Redis contra fuerza bruta.
  3. **`judicial-service` (`:8082`):** expedientes, depósitos versionados, beneficiarios, cuatro ojos, PDFs informativos y Outbox.
  4. **`reports-service` (`:8083`):** ingesta asíncrona idempotente (Inbox durable) y consultas de trazabilidad/anomalías.
  5. **`frontend/`:** 14 páginas con guardas RBAC y portal exclusivo para beneficiarios.

> **Notas del expositor:**  
> Resumir la propuesta en una vista funcional de cinco bloques, señalando cómo cada servicio responde a una responsabilidad acotada.

---

## Diapositiva 7 — Arquitectura distribuida

**Tiempo estimado:** 1:10

### Contenido visual
```mermaid
flowchart TB
    SPA["Frontend SPA (React 19 / Nginx)"]
    GW["API Gateway (:8080)<br/>WebFlux + JWKS + Saneamiento"]
    ID["Identity Service (:8081)<br/>JWT RS256 + RBAC"]
    JUD["Judicial Service (:8082)<br/>Dominio + Cuatro Ojos + PDF"]
    REP["Reports Service (:8083)<br/>Inbox + Trazabilidad"]
    PG_ID[("identity_db")]
    PG_JUD[("judicial_db")]
    PG_REP[("reports_db")]
    REDIS[("Redis 7<br/>Fuerza bruta / Rate-limit")]
    RMQ["RabbitMQ 3<br/>scs.judicial.events"]

    SPA -->|"REST + JWT"| GW
    GW --> ID
    GW --> JUD
    GW --> REP
    ID --> PG_ID
    ID --> REDIS
    JUD --> PG_JUD
    REP --> PG_REP
    JUD -->|"Outbox at-least-once"| RMQ
    RMQ -->|"Consumidor (desactivado por defecto)"| REP
```

- **Detalle clave:** entrega **at-least-once** desde `OutboxPublisherService` (`FOR UPDATE SKIP LOCKED`, *Publisher Confirms*, *Full Jitter*); en `reports-service`, `ExpedienteEventoConsumer` inicia con `autoStartup="${app.rabbitmq.listener.enabled:false}"`.

> **Notas del expositor:**  
> Explicar la separación entre plano síncrono (SPA -> Gateway -> servicios) y plano asíncrono (Outbox -> RabbitMQ -> Inbox). Mencionar explícitamente que el consumidor AMQP está desactivado por defecto por configuración segura.

---

## Diapositiva 8 — Diseño de bases de datos

**Tiempo estimado:** 1:00

### Contenido visual
- **Aislamiento lógico en PostgreSQL 16** con roles separados por servicio (`*_admin`/`*_migrator` para Flyway y `*_app` para ejecución):

| Base de datos | Migraciones | Tablas principales reales |
|---|---|---|
| **`identity_db`** | `V1..V9` | `usuario`, `rol`, `permiso`, `usuario_rol`, `rol_permiso`, `refresh_token`, `auditoria_identity`, `password_reset_token` |
| **`judicial_db`** | `V1..V15` | `beneficiario` (`tipo_identidad` en `V14`; identidad `DEMO_DEV` solo para datos ficticios del perfil `dev` en `V15`), `expediente`, `beneficiario_expediente`, `deposito_judicial`, `deposito_version`, `solicitud_cambio`, `historial_deposito`, `outbox_event`, `auditoria_judicial`, `mensaje_consumido`, `auditoria_reporte_descarga` |
| **`reports_db`** | `V1..V8` | Esquema `reports`: `inbox_recepcion_amqp` (particionada), `inbox_deduplicacion`, `evento_candidato`, `anomalia_evento`, `log_auditoria_operacion`, `inbox_dlq_outbox` |

```mermaid
erDiagram
    EXPEDIENTE ||--o{ DEPOSITO_JUDICIAL : "contiene"
    EXPEDIENTE ||--o{ BENEFICIARIO_EXPEDIENTE : "vincula"
    BENEFICIARIO ||--o{ BENEFICIARIO_EXPEDIENTE : "asociado"
    DEPOSITO_JUDICIAL ||--o{ DEPOSITO_VERSION : "versiona"
    DEPOSITO_JUDICIAL ||--o{ HISTORIAL_DEPOSITO : "registra"
    EXPEDIENTE ||--o{ SOLICITUD_CAMBIO : "origina"
    DEPOSITO_JUDICIAL ||--o{ SOLICITUD_CAMBIO : "motiva"
```

> **Notas del expositor:**  
> Destacar que ningún servicio consulta la base de datos de otro. Señalar el versionado inmutable en `deposito_version` y `historial_deposito`, y la migración `V14` (`ADR-016`) que aísla los identificadores sintéticos `k6` de los DNI productivos.

---

## Diapositiva 9 — Flujo de consulta y seguimiento

**Tiempo estimado:** 1:00

### Contenido visual
```mermaid
sequenceDiagram
    actor PJ as Personal Judicial
    actor PV as Personal Validador
    participant GW as API Gateway
    participant JUD as Judicial Service
    participant RMQ as RabbitMQ
    participant REP as Reports Service

    PJ->>GW: POST /api/v1/solicitudes-cambio
    GW->>JUD: Solicitud + X-Correlation-Id
    JUD->>JUD: Registra solicitud + outbox_event
    PV->>GW: GET /api/v1/solicitudes-cambio/pendientes
    PV->>GW: POST /api/v1/solicitudes-cambio/{id}/aprobar
    JUD->>JUD: Valida cuatro ojos + actualiza deposito_version
    JUD-->>RMQ: Publica JudicialEventEnvelope (at-least-once)
    RMQ-->>REP: Entrega si listener.enabled=true (Inbox idempotente)
```

- **Portal del beneficiario:** consulta paginada (`/api/v1/mis-expedientes`, `/api/v1/mis-depositos`), historial y descarga de PDF **informativo** generado directamente en `judicial-service` (`ADR-015`).

> **Notas del expositor:**  
> Recorrer el ciclo completo: solicitud de cambio, control dual en `/pendientes`, publicación Outbox y consulta del beneficiario. Explicar por qué `ADR-015` decidió renderizar los PDFs informativos en `judicial-service` (consistencia `READ COMMITTED` inmediata sin duplicar datos financieros).

---

## Diapositiva 10 — Seguridad y RBAC

**Tiempo estimado:** 1:00

### Contenido visual
- **Defensa en profundidad implementada:**
  1. **Autenticación (`identity-service`):** JWT **RS256** (`access-token` `900s`), `refresh-token` (`7d`) con rotación y detección de reuso (`TokenCompromisedException`), clave pública en `/.well-known/jwks.json`.
  2. **Perímetro (`api-gateway`):** `UntrustedIdentityHeadersGlobalFilter` elimina cabeceras `X-User*`, `X-Roles`, `X-Authorities`, `X-Forwarded-User` y `X-Diagnostic-Key` antes de enrutar.
  3. **Autorización granular (`@PreAuthorize`):** 4 roles (`ADMINISTRADOR`, `PERSONAL_JUDICIAL`, `PERSONAL_VALIDADOR`, `BENEFICIARIO`) y 13+ *authorities* específicas.
  4. **Regla de cuatro ojos (`SolicitudCambioService`):** prohíbe autoaprobación y separa `ASOCIACION_REVOCAR_VALIDAR` de `DEPOSITO_VALIDAR`.
  5. **Anti-abuso Redis:** bloqueo por fuerza bruta y *rate-limiting* en recuperación de contraseña (**único uso real de Redis**; Cache-Aside no implementado).

> **Notas del expositor:**  
> Enfatizar que la seguridad no depende de ocultar rutas en frontend: el Gateway sanea cabeceras suplantadas y cada endpoint backend valida su autoridad con `@PreAuthorize`.

---

## Diapositiva 11 — Interfaz del sistema

**Tiempo estimado:** 0:50

### Contenido visual
- **14 páginas implementadas** en `frontend/src/pages/` con identidad cromática institucional (`--pj-crimson: #8b1d24`, `--pj-slate: #2b303a`, `--pj-ivory: #fcfbfa`):

| Área | Páginas implementadas | Capacidades verificadas en JSDOM/Vitest |
|---|---|---|
| **Pública / Acceso** | `HomePage`, `LoginPage`, `ForgotPasswordPage`, `ResetPasswordPage`, `NotFoundPage` | Flujo de login, recuperación y renovación silenciosa de token |
| **Operativa interna** | `JudicialAreaPage`, `ConsultaPage`, `AdminAreaPage` | Bandeja `/pendientes` (`SolicitudesValidacionPanel`), filtro `tipoCambio`, `PageResponse`, `AbortController` |
| **Portal Beneficiario** | `BeneficiaryHomePage`, `MisExpedientesPage`, `MiExpedienteDetailPage`, `MisDepositosPage`, `MiDepositoDetailPage`, `BeneficiaryProfilePage` | Guardas RBAC por rol, consulta acotada al beneficiario y descarga de PDF informativo |

- **Estado de verificación UI:** **Verificada** en JSDOM: **120/120** pruebas Vitest en 21 archivos en `TASK-68` (01/12/2026) y **3049/3049** en 81 archivos en la última ejecución completa del 13/12/2026 (4 de 17 ejecuciones completas de ese día registraron un fallo intermitente); **Pendiente** la ejecución E2E en navegador real (Playwright/Cypress).
- **Capturas:** corresponden a la **versión del prototipo anterior al rediseño visual**. El rediseño solo se ha revisado con capturas de las páginas públicas; las vistas con sesión no se han vuelto a capturar.

> **Notas del expositor:**  
> Mostrar la organización real de las 14 vistas y su coherencia visual con la paleta del Poder Judicial, aclarando con honestidad académica que las capturas son de la versión anterior al rediseño, que la verificación UI corresponde a Vitest + JSDOM (120/120 en `TASK-68`; 3049/3049 en la última ejecución completa del 13/12/2026) y que el E2E en navegador real queda como trabajo futuro. La última ejecución completa registrada aprobó 3049/3049 pruebas. Durante el 13/12 se realizaron 17 ejecuciones completas: 13 finalizaron sin fallos y 4 registraron un fallo intermitente relacionado con timeouts o esperas agotadas. Por tanto, el resultado final es satisfactorio, aunque persiste una variabilidad ocasional que debe considerarse en la evaluación de estabilidad.

---

## Diapositiva 12 — Implementación tecnológica

**Tiempo estimado:** 0:50

### Contenido visual
- **Stack verificado en código y configuración:**
  - **Backend:** Java 21, Spring Boot 3.3.6, Spring Cloud Gateway (WebFlux), Spring Security OAuth2 Resource Server, Flyway, OpenPDF (`ADR-015`).
  - **Datos y mensajería:** PostgreSQL 16 (3 BDs lógicas), Redis 7, RabbitMQ 3 (`Topic` exchange `scs.judicial.events` + DLX/DLQ).
  - **Frontend:** React 19, TypeScript, Vite 8, `oxlint`, Vitest + Testing Library (120/120 en `TASK-68`; 3049/3049 en la última ejecución completa del 13/12/2026).
  - **Contenedores y CI (configurados):** [compose.yaml](../compose.yaml), [Dockerfile.backend](../Dockerfile.backend) (usuario no root `10001:10001`), [ci.yml](../.github/workflows/ci.yml) *(CI configurada, sin evidencia de corrida reciente en la rama)*. **CD no implementado:** las imágenes se construyen sin publicarse y no se despliegan.
  - **Observabilidad actual:** `/actuator/health` en los 4 servicios; `/actuator/prometheus` solo en `identity` y `judicial` (**sin** Grafana/Loki/OTel desplegados).

> **Notas del expositor:**  
> Presentar la ficha técnica exacta de versiones y señalar con claridad qué componentes de infraestructura están configurados versus desplegados: hay CI configurada, pero no despliegue continuo (CD).

---

## Diapositiva 13 — Pruebas y resultados

**Tiempo estimado:** 1:15

### Contenido visual
- **Resultados offline reproducibles (`TASK-68`, ejecución del 01/12/2026):**

| Componente | Ejecutadas | Aprobadas | Fallos / Errores | Estado |
|---|---|---|---|---|
| **Frontend Lint (`oxlint`)** | — | — | `0` errores (`6` warnings) | Exit `0` |
| **Frontend Tests (`vitest`)** | **`120`** | **`120`** | `0` / `0` | Exit `0` (`35.37s`) |
| **Frontend Build (`vite`)** | — | — | `0` | Exit `0` (`1.22s`) |
| **`api-gateway`** | **`5`** | **`5`** | `0` / `0` | Exit `0` (`20.283s`) |
| **`identity-service`** | **`352`** | **`352`** | `0` / `0` | Exit `0` (`01:06m`) |
| **`judicial-service`** | **`296`** | **`295`** | `0` / **`1`** *(loopback)* | Exit `1` (`55.838s`) |
| **`reports-service`** | **`131`** | **`131`** | `0` / `0` | Exit `0` (`37.221s`) |
| **TOTAL `TASK-68`** | **`904`** | **`903`** | **`0` / `1` entorno** | **Parcial Judicial** |

- **Otras pruebas (separadas de `TASK-68`):** Python k6 offline `74/77` (`3` omitidas por symlinks en Windows) y Node k6 offline `5/5`; suite Node actual (`test_beneficiary_api.mjs`) `30/30`.
- **Carga local controlada (13/12/2026):** ver diapositiva 14.
- **Integración histórica (02–07/12/2026, informes Surefire, fuera de `TASK-68`):** `38` de `54` clases actuales con alguna ejecución exitosa: `api-gateway` 40/40 (`MockWebServer`, sin Docker), `identity-service` 48/48 (9 clases con Testcontainers), `reports-service` 146/146 (Testcontainers) y `judicial-service` incompleto (56 aprobadas, 8 errores y 39 omitidas por falta de Docker; 7 de 23 clases con éxito).
- **No ejecutado:** integración completa en un único ciclo con Docker, E2E en navegador real y carga `TASK-64K` en infraestructura desechable (**`NO APTO`**).

> **Notas del expositor:**  
> Leer exactamente los números de `TASK-68`: 904 ejecutadas, 903 aprobadas y 1 error de entorno (`IOException: Unable to establish loopback connection` en `RestClientIdentityUserClientTest`) causado por restricción de sockets del sandbox Windows. No sumar las pruebas k6 offline ni las ejecuciones históricas de integración a `TASK-68`. Presentar la integración como histórica y parcial (38 de 54 clases con éxito, en días distintos), no como una ejecución integral actual, y no presentar `TASK-64K` (infraestructura desechable) como ejecutada. La carga local controlada se presenta en la diapositiva siguiente.

---

## Diapositiva 14 — Pruebas de carga locales (k6)

**Tiempo estimado:** 0:50

### Contenido visual
- **Encabezado:** Pruebas k6 locales controladas · 13 de diciembre de 2026.
- **Resultados durante la meseta** (estado: **Medido · local**):

| Indicador | 15 VUs | 20 VUs |
|---|---|---|
| Meseta real | `91 s` | `91 s` |
| Peticiones en la meseta | **`2.654`** | **`3.524`** |
| Peticiones por segundo | **≈ `29,2`** | **≈ `38,7`** |
| p95 / p99 (meseta) | **`29,4` ms** / `45,1` ms | **`33,7` ms** / `48,2` ms |
| Errores HTTP (401, 4xx, 5xx) | `0` | `0` |
| Checks | `11.316 / 11.316` | **`16.182 / 16.182`** |
| Recursos del equipo | CPU máx. `77 %` | RAM libre mínima **`1,37 GB`** · CPU máx. `82 %` |

- **Condiciones de la medición (alcance acotado):** portátil local con perfil `dev` (no es entorno productivo); un único token y un único beneficiario para todas las VUs; solo 2 endpoints `GET` (`/api/v1/mis-expedientes` y `/api/v1/mis-depositos`). No equivale a 20 usuarios reales ni se extrapola a más carga.
- **Observaciones pendientes (sin causa confirmada):**
  - `judicial-service`: ráfaga aislada de CPU (`314,7 %` durante ≈ 1 s), con hipótesis de pausa de la JVM (GC) no confirmada.
  - `identity-service`: memoria creciente entre sesiones de prueba (`640` → `893` MiB).
  - `TASK-64K` en infraestructura desechable: sigue **`NO APTO`**.

> **Notas del expositor:**  
> Presentar los resultados medidos el 13/12/2026 en un portátil local con perfil `dev`: 15 VUs y 20 VUs, cada una con meseta real de 91 s, 0 errores HTTP y todos los checks correctos (11.316/11.316 y 16.182/16.182). Con 20 VUs: 3.524 peticiones en la meseta, ≈ 38,7 peticiones/s y p95 de 33,7 ms. Aclarar que todas las VUs compartieron un único token y un único beneficiario y que solo se consultaron dos endpoints de lectura: no equivale a 20 usuarios reales en todos los flujos, no es una prueba de producción y no permite afirmar capacidad para cifras mayores. Mencionar como observaciones pendientes, sin causa confirmada, la ráfaga aislada de CPU de `judicial-service` y el crecimiento de memoria de `identity-service`. `TASK-64K` en infraestructura desechable sigue `NO APTO`.

---

## Diapositiva 15 — Limitaciones y trabajo futuro

**Tiempo estimado:** 0:50

### Contenido visual
- **Limitaciones reales identificadas:**
  1. Integración incompleta: 16 de 23 clases de `judicial-service` sin ejecución válida (sin Docker, 05/12/2026) y sin ciclo único reciente de las 54 clases.
  2. Error de loopback en `RestClientIdentityUserClientTest` dentro del sandbox Windows.
  3. Sin pruebas E2E en navegador real; carga medida solo en local hasta 20 VUs y `TASK-64K` permanece `NO APTO`.
  4. Observabilidad parcial (sin Prometheus/Grafana/Loki/OTel desplegados) y sin Cache-Aside en Redis.
  5. `notifications_db` aprovisionada sin `notifications-service`; sin módulo de constancias oficiales (solo diseñado); sin integración SIJ / Banco de la Nación; sin despliegue productivo, CD, dominio/DNS ni CDN.
  6. Escalabilidad solo diseñada: servicios sin estado y una base por servicio, sin réplicas ni prueba de escalado horizontal.
- **Hoja de ruta inmediata:**
  - Ejecutar en un único ciclo, con Docker/CI, las 54 clases de integración (16 pendientes en `judicial-service`) sin bloqueo loopback.
  - Completar aprovisionamiento desechable (`TASK-64J`) para habilitar `TASK-64K`.
  - Incorporar Playwright E2E y stack Prometheus + Grafana + Loki + OpenTelemetry.
  - Diagnóstico de la JVM: confirmar la causa de las ráfagas de CPU de `judicial-service` y del crecimiento de memoria de `identity-service`.

> **Notas del expositor:**  
> Mostrar madurez de ingeniería reconociendo cada brecha abierta (integración de `judicial-service` incompleta, carga medida solo en local hasta 20 VUs con `TASK-64K` `NO APTO`, sin CD, dominio/DNS ni CDN, y escalabilidad no probada) y su plan de cierre concreto sin maquillar limitaciones.

---

## Diapositiva 16 — Conclusiones

**Tiempo estimado:** 0:45

### Contenido visual
1. **Arquitectura sólida y verificable:** 4 microservicios + SPA React 19 desacoplados con bases de datos independientes (`identity_db`, `judicial_db`, `reports_db`).
2. **Seguridad y control dual implementados:** JWT RS256/JWKS, saneamiento en Gateway, RBAC `@PreAuthorize` y principio de cuatro ojos en cambios y revocaciones.
3. **Respaldo empírico offline:** **903/904** pruebas automatizadas aprobadas en `TASK-68` del 01/12/2026, que incluyen 120/120 Vitest (más `74/77` Python y `5/5` Node offline para preparación k6). Carga local k6: `0` errores HTTP con 20 VUs en meseta de 91 s.
4. **Rigor y transparencia académica:** separación explícita entre lo implementado/verificado y lo pendiente de integración completa con Docker, navegador real, carga en infraestructura representativa, CD y despliegue productivo.

> **Notas del expositor:**  
> Cerrar agradeciendo al jurado y quedando disponible para preguntas sobre arquitectura, decisiones `ADR-015`/`ADR-016`, seguridad o estrategia de pruebas.
