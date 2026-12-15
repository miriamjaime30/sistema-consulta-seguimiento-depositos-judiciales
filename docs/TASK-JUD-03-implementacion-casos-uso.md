# TASK-JUD-03: Implementación de Casos de Uso y Lógica de Negocio del Judicial Service

**Proyecto:** Sistema Web de Consulta y Seguimiento de Depósitos Judiciales  
**Institución:** Corte Superior de Justicia de Ayacucho  
**Microservicio:** `judicial-service`  
**Rama:** `main`  
**HEAD Base Esperado:** `3076d237bf2cae7680d5167caaa7ccff7620c724`  
**Fecha:** 2026-11-18  
**Tipo:** Implementación controlada, pruebas unitarias e integración PostgreSQL 16, documentación y commit Git  

---

## 1. Resumen Ejecutivo y Alcance

En cumplimiento de los requerimientos de **TASK-JUD-03**, se ha desarrollado e integrado la primera capa funcional y de lógica de negocio para el microservicio `judicial-service`, transformando las decisiones de diseño arquitectónico y de dominio formalizadas en TASK-JUD-01-R1 a R11 y TASK-JUD-02-R1 a R2 en componentes ejecutables, testeados y validados.

### 1.1. Casos de Uso Cubiertos

| Código | Caso de Uso | Capa de Servicio | Endpoints REST | Mecanismos de Protección |
|---|---|---|---|---|
| **CU-01** | Gestión de Expedientes Judiciales | `ExpedienteService` | `POST /api/v1/expedientes`<br>`GET /api/v1/expedientes/{id}`<br>`GET /api/v1/expedientes/numero/{numero}` | Validación de coherencia y formato judicial (`ExpedienteValidator`), unicidad en DB, distrito judicial configurable (`DT-01`). |
| **CU-02** | Registro y Gestión de Beneficiarios | `BeneficiarioService` | `POST /api/v1/beneficiarios`<br>`GET /api/v1/beneficiarios/{id}` | Acceso exclusivo personal judicial interno. Restricción estricta: DNI nunca expuesto en logs ni auditoría; sin rol público `BENEFICIARIO`. |
| **CU-03** | Vinculación Temporal Beneficiario-Expediente | `AsociacionService` | `POST /api/v1/asociaciones`<br>`POST /api/v1/asociaciones/{id}/desvincular`<br>`POST /api/v1/asociaciones/{id}/revocar`<br>`GET /api/v1/asociaciones/historial` | Doble barrera de unicidad activa (aplicación + índice parcial `uq_beneficiario_expediente_activo`). Desvinculación ordenada (`INACTIVO`) y revocatoria inmediata (`REVOCADO`). |
| **CU-04** | Registro y Consulta de Depósitos Judiciales | `DepositoService` | ~~`POST /api/v1/depositos`~~ (retirado: responde `410 Gone` desde TASK-77F; el alta se registra como solicitud `ALTA_DEPOSITO` en `POST /api/v1/solicitudes-cambio`)<br>`GET /api/v1/depositos/{id}` | Inserción atómica en una sola `@Transactional`: creación de `deposito_judicial` + versión inicial `deposito_version` (v1) + `historial_deposito` + `auditoria_judicial` + `outbox_event`. |
| **CU-05** | Gestión de Versiones Históricas de Depósitos | `DepositoService` | `GET /api/v1/depositos/{id}/version-vigente`<br>`GET /api/v1/depositos/{id}/versiones`<br>`POST /api/v1/depositos/{id}/versiones` | Desactivación unidireccional (`TRUE → FALSE`), creación de nueva versión inmutable (`es_vigente = TRUE`), validado por trigger `trg_deposito_version_inmutabilidad`. Rechazo en estados terminales. |
| **CU-06** | Registro y Revisión de Solicitudes de Cambio | `SolicitudCambioService` | `POST /api/v1/solicitudes-cambio`<br>`GET /api/v1/solicitudes-cambio/pendientes`<br>`GET /api/v1/solicitudes-cambio/{id}`<br>`GET /api/v1/solicitudes-cambio/deposito/{id}` | Soporta tipos `ALTA_DEPOSITO`, `MODIFICACION_DEPOSITO`, `ANULACION_DEPOSITO`. Transiciones de estado estrictas: `PENDIENTE` → `APROBADA` / `OBSERVADA` / `RECHAZADA`. |
| **CU-07** | Aprobación/Observación y Separación de Responsabilidades | `SolicitudCambioService` | `POST /api/v1/solicitudes-cambio/{id}/aprobar`<br>`POST /api/v1/solicitudes-cambio/{id}/observar`<br>`POST /api/v1/solicitudes-cambio/{id}/rechazar` | **Principio de cuatro ojos**: Rechazo categórico si `id_usuario_valida == id_usuario_registra` (`AutoaprobacionException`). Respaldado por `chk_solicitud_cuatro_ojos` en PostgreSQL. |
| **CU-08** | Historial y Auditoría de Operaciones | `AuditoriaJudicialService` | Registro transversal en cada mutación | Tabla `auditoria_judicial` inmutable y append-only (trigger `trg_auditoria_judicial_inmutabilidad`). Prohibido almacenar tokens, passwords o DNI en payload de auditoría. |
| **CU-09** | Registro Transaccional de Eventos Outbox | `OutboxService` | Integrado transaccionalmente en CU-04, CU-05 y CU-07 | Tabla `outbox_event` bajo leasing atómico, control de idempotencia y validación de invariantes estructurales. |

---

## 2. Decisiones Técnicas y Arquitectura de la Implementación

### 2.1. Gestión de Identidad y Seguridad (Extracción de `sub` como UUID)
- **Extracción de Identidad:** En todos los controladores (`ExpedienteController`, `BeneficiarioController`, `AsociacionController`, `DepositoController`, `SolicitudCambioController`), la identidad del usuario operador se obtiene exclusivamente de `Authentication.getName()`, el cual corresponde al claim `sub` del Access Token JWT validado criptográficamente por `JwtTokenValidator`.
- **Inviolabilidad:** Bajo ninguna circunstancia se confía en un identificador de usuario enviado en el cuerpo JSON de la petición HTTP (`request body`).
- **Control de Roles:** Basado en `@PreAuthorize` con roles canónicos de Identity Service: `ROLE_PERSONAL_JUDICIAL`, `ROLE_PERSONAL_VALIDADOR`, `ROLE_ADMINISTRADOR`. No se inventaron roles inexistentes en Identity como `ROLE_BENEFICIARIO`.

### 2.2. Manejo Centralizado de Excepciones (`GlobalExceptionHandler`)
Se implementó `GlobalExceptionHandler` anotado con `@RestControllerAdvice` cubriendo los siguientes códigos HTTP estandarizados y sanitizados:
- **`404 NOT FOUND`:** `ExpedienteNotFoundException`, `BeneficiarioNotFoundException`, `SolicitudNotFoundException`, `DepositoNotFoundException`.
- **`409 CONFLICT`:** `AsociacionDuplicadaException`, `DataIntegrityViolationException`, `ObjectOptimisticLockingFailureException` (concurrencia optimista).
- **`422 UNPROCESSABLE ENTITY`:** `AutoaprobacionException` (cuatro ojos violado), `AsociacionNoActivaException`, `EstadoInvalidoException`, `IllegalStateException`.
- **`400 BAD REQUEST`:** `MethodArgumentNotValidException` (Bean Validation en DTOs con lista de campos fallidos).
- **`401 UNAUTHORIZED`:** `BadCredentialsException`.
- **`403 FORBIDDEN`:** `AccessDeniedException`.
- **`500 INTERNAL SERVER ERROR`:** Genérico con enmascaramiento estricto de stack traces y detalles internos.

### 2.3. Transaccionalidad Atómica y Consistencia
- **Registro de Depósito (CU-04):** Se ejecuta dentro de una única transacción física `@Transactional`. Si la inserción de la versión, el historial, la auditoría o el outbox fallan, se realiza rollback completo de la transacción, evitando registros huérfanos.
- **Versionamiento (CU-05):** La desactivación de la versión previa (`UPDATE deposito_version SET es_vigente = false`) y la creación de la nueva versión ocurren en la misma transacción, garantizando que el índice parcial único `uq_deposito_version_vigente` nunca sea violado y que siempre exista exactamente una versión vigente por depósito.
- **Cuatro Ojos (CU-07):** La aprobación verifica programáticamente `validarCuatroOjos(idRegistra, idValida)` antes de emitir la actualización, evitando llamadas innecesarias a la base de datos y respaldándose en el constraint PostgreSQL `chk_solicitud_cuatro_ojos`.

---

## 3. Estructura de Paquetes y Clases Creadas

```
services/judicial-service/src/main/java/pe/gob/pj/ayacucho/judicial/
├── audit/
│   └── service/
│       └── AuditoriaJudicialService.java
├── beneficiary/
│   ├── controller/
│   │   ├── AsociacionController.java
│   │   └── BeneficiarioController.java
│   ├── dto/
│   │   ├── AsociacionResponse.java
│   │   ├── BeneficiarioResponse.java
│   │   ├── CrearAsociacionRequest.java
│   │   └── RegistrarBeneficiarioRequest.java
│   └── service/
│       ├── AsociacionService.java
│       └── BeneficiarioService.java
├── change_request/
│   ├── controller/
│   │   └── SolicitudCambioController.java
│   ├── dto/
│   │   ├── RegistrarSolicitudCambioRequest.java
│   │   └── SolicitudCambioResponse.java
│   └── service/
│       └── SolicitudCambioService.java
├── deposit/
│   ├── controller/
│   │   └── DepositoController.java
│   ├── dto/
│   │   ├── DepositoResponse.java
│   │   ├── DepositoVersionResponse.java
│   │   ├── NuevaVersionDepositoRequest.java
│   │   └── RegistrarDepositoRequest.java
│   └── service/
│       └── DepositoService.java
├── expediente/
│   ├── controller/
│   │   └── ExpedienteController.java
│   ├── dto/
│   │   ├── ExpedienteResponse.java
│   │   └── RegistrarExpedienteRequest.java
│   └── service/
│       └── ExpedienteService.java
└── shared/
    ├── exception/
    │   ├── AsociacionDuplicadaException.java
    │   ├── AsociacionNoActivaException.java
    │   ├── AutoaprobacionException.java
    │   ├── BeneficiarioNotFoundException.java
    │   ├── DepositoNotFoundException.java
    │   ├── EstadoInvalidoException.java
    │   ├── ExpedienteNotFoundException.java
    │   ├── GlobalExceptionHandler.java
    │   └── SolicitudNotFoundException.java
    └── service/
        └── OutboxService.java
```

---

## 4. Resultados de la Suite de Pruebas

### 4.1. Pruebas Unitarias Nuevas (34 pruebas)
Se implementaron 5 clases de pruebas unitarias basadas en JUnit 5 y Mockito:
1. **`ExpedienteServiceTest` (6 pruebas):**
   - Registro con datos válidos y auditoría.
   - Detección de número duplicado (`DataIntegrityViolationException`).
   - Formato inválido de número de expediente (`IllegalArgumentException`).
   - Incoherencia entre año de texto y atributo numérico.
   - Consulta exitosa por número y búsqueda por ID inexistente (`ExpedienteNotFoundException`).
2. **`BeneficiarioServiceTest` (4 pruebas):**
   - Registro válido con auditoría sin exponer DNI.
   - Detección de DNI duplicado (`DataIntegrityViolationException`).
   - Búsqueda por ID existente e inexistente (`BeneficiarioNotFoundException`).
3. **`AsociacionServiceTest` (8 pruebas):**
   - Creación válida de asociación activa.
   - Prevención de asociación activa duplicada (`AsociacionDuplicadaException`).
   - Validación de existencia de beneficiario y expediente.
   - Desvinculación de asociación activa (`INACTIVO`, fechaFin seteada, desautorizado).
   - Rechazo de desvinculación sobre asociación no activa.
   - Revocación formal (`REVOCADO`).
   - Historial de asociaciones ordenado por fecha de inicio.
4. **`DepositoServiceTest` (7 pruebas):**
   - Registro atómico de depósito + versión 1 + historial + auditoría + outbox.
   - Rechazo de número de depósito duplicado.
   - Validación de asociación activa requerida para vincular beneficiario (`AsociacionNoActivaException`).
   - Creación de nueva versión: desactivación previa + inserción de versión vigente + outbox.
   - Rechazo de versionamiento sobre depósito en estado terminal (`COBRADO_TOTAL`).
   - Consulta de versión vigente y listado histórico completo.
5. **`SolicitudCambioServiceTest` (9 pruebas):**
   - Registro de solicitud en estado inicial `PENDIENTE`.
   - Aprobación por validador diferente al registrador (éxito cuatro ojos + outbox).
   - **Rechazo estricto de autoaprobación** cuando el validador es el mismo registrador (`AutoaprobacionException`).
   - Observación con motivo obligatorio (`OBSERVADA`).
   - Rechazo si el motivo de observación está vacío.
   - Rechazo formal de solicitud con motivo obligatorio (`RECHAZADA`).
   - Rechazo si el motivo de rechazo está vacío.
   - Listado filtrado de solicitudes en estado `PENDIENTE`.
   - Consulta por ID inexistente (`SolicitudNotFoundException`).

### 4.2. Pruebas de Integración Reales con PostgreSQL 16 (7 pruebas)
Ejecutadas contra el contenedor temporal aislado `postgres:16-alpine` en el puerto `5433`:
- `PostgreSql16RealIntegrationTest` (6 pruebas):
  - `01. Flyway ejecuta exitosamente la migración V1 y es idempotente`: **APROBADO**.
  - `02. Verificar existencia de las 9 tablas, vista auditoria, triggers e índices`: **APROBADO**.
  - `03. Inmutabilidad en deposito_version: modificación de campos sustantivos y DELETE prohibidos`: **APROBADO**.
  - `04. Inmutabilidad en bitácoras (historial y auditoría) y prohibición de DELETE físico en expediente y depósito`: **APROBADO**.
  - `05. Invariantes del Outbox: estados válidos e inserciones incoherentes rechazadas`: **APROBADO**.
  - `06. Privilegios efectivos: judicial_app limitado a DML autorizado; DDL y DELETE denegados`: **APROBADO**.
- `PostgreSql16JpaValidationTest` (1 prueba):
  - Validación estructural de las 9 entidades JPA contra el esquema físico con `hibernate.ddl-auto=validate`: **APROBADO**.

### 4.3. Resumen Consolidado Maven
```text
[INFO] -------------------------------------------------------
[INFO]  T E S T S
[INFO] -------------------------------------------------------
...
[INFO] Results:
[INFO] 
[INFO] Tests run: 77, Failures: 0, Errors: 0, Skipped: 0
[INFO] 
[INFO] ------------------------------------------------------------------------
[INFO] BUILD SUCCESS
[INFO] ------------------------------------------------------------------------
[INFO] Total time:  20.295 s
[INFO] Finished at: 2026-11-18T16:52:03-05:00
[INFO] ------------------------------------------------------------------------
```

---

## 5. Aislamiento y Verificación de Entorno

1. **Contenedores de Infraestructura:**
   - Contenedor temporal `scs_postgres_r3_temp` detenido y eliminado limpiamente al finalizar la verificación.
   - Los contenedores preexistentes (`scs_postgres`, `scs_rabbitmq`, `scs_redis`) permanecen operativos, saludables y sin modificaciones.
2. **Preservación del Workspace:**
   - Los 10 archivos modificados en `services/identity-service/` fueron respetados y no se alteraron.
   - No se modificaron `.env`, `.env.example`, `compose.yaml` ni archivos de infraestructura compartida.
   - Ningún cambio fue enviado mediante `git push`.
