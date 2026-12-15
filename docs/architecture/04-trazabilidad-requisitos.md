# 04 — Trazabilidad de Requisitos (Requisito → Diseño → Implementación → Verificación)

**Base verificada:** rama `main`, commit `9227e35` (fusión del PR #5, 14/12/2026). El código de servicios y frontend es idéntico en `cf860d8` (fusión del PR #6, que solo modificó tres scripts k6).  
**Requisitos de referencia:** `RF-01..RF-40` y `RNF-01..RNF-20` de [Documento_Original_v0.docx](../Documento_Original_v0.docx), con su numeración original.  
**Documentos relacionados:** [01 — Arquitectura y SDD](./01-arquitectura-sistema-y-sdd.md) · [02 — Contratos](./02-contratos-servicios-y-eventos.md) · [03 — Seguridad y observabilidad](./03-seguridad-rbac-escalabilidad-observabilidad.md) · [ADR-015](../decisiones/ADR-015-generacion-reportes-depositos-judicial-service.md) · [ADR-016](./decisions/ADR-016-identificador-sintetico-beneficiario-k6.md) · [Informe final](../informe-final-proyecto.md)

---

## 1. Origen del SDD (consolidación *as-built*)

- **Diseño original, previo al desarrollo:** [Documento_Original_v0.docx](../Documento_Original_v0.docx) se elaboró al inicio del proyecto. Además de `RF-01..RF-40`, `RNF-01..RNF-20` y los casos de uso `CU-01..CU-40`, contiene reglas de negocio, flujo de validación, 8 criterios de aceptación, matrices de trazabilidad de RF/RNF y de módulos con pruebas, diagrama de clases UML, modelo entidad-relación, diccionario de datos y los diagramas de actividades (`DA-02..DA-06`), secuencia (`DS-01..DS-06`), estados (`DE-01..DE-04`), componentes (`DC-01..DC-07`), despliegue (`DD-01..DD-07`) e integración (`DI-01..DI-02`).
- **SDD actual (`01..04`), consolidado *as-built*:** se **consolidó a posteriori a partir de ese diseño original y del código implementado** en `main`. Describe la arquitectura tal como quedó construida. **No** afirma que su contenido existiera tal cual antes del desarrollo: parte del diseño (por ejemplo, Outbox/Inbox, *fencing tokens*, ADR-015 y ADR-016) se decidió durante la implementación y se aparta del diseño original.
- **Correspondencia entre ambos:** §7 compara cada artefacto del diseño original con lo construido, y §8 relaciona los 8 criterios de aceptación originales con pruebas concretas.
- **Identificadores:** `RF-xx` y `RNF-xx` designan **siempre** los requisitos originales. Las capacidades propias que el SDD agrupaba antes como `RF-01..RF-05` y `RNF-01..RNF-03` se renombran como `CAP-01..CAP-08` (§4) para evitar colisiones.

---

## 2. Criterios de estado y fuentes de evidencia

| Estado | Criterio |
|---|---|
| **Verificado** | Existe implementación en `main` **y** una verificación concreta: prueba automatizada aprobada en la CI del PR #5 o, solo donde se indica, inspección estructural del repositorio. |
| **Parcial** | La implementación cubre solo una parte del requisito, o la evidencia es insuficiente, local o no reproducible desde el repositorio. |
| **Pendiente** | No existe implementación en `main` o no existe evidencia que la respalde. |

| Código | Fuente de evidencia |
|---|---|
| **CI-5** | CI del PR #5 (run `49370934381`, commit `f0f2e41`, árbol idéntico al de `main` `9227e35`): **1259/1259** pruebas aprobadas según los informes de sus artefactos (`api-gateway` 67, `identity-service` 369, `judicial-service` 426, `reports-service` 277, frontend 120). |
| **INSP** | Inspección del código, las migraciones o la estructura del repositorio en `main`. No es una prueba automatizada. |
| **LOCAL** | Ejecución local documentada en el informe final, con datos fuera del repositorio: §15.3 (árbol local con cambios no publicados) y §15.6 (entorno aislado construido desde `main` `cf860d8`). |
| **E2E-S** | Pruebas E2E y de integración de servicios del 14/12/2026 (informe final §15.5): **98/98** sobre código de servicios idéntico al de `main`; 33 (etapas 1, 3, 4 y 5) con contenedores Testcontainers y 65 de seguridad de Actuator ejecutadas sin arrancar contenedores; sin navegador real. |

> **Distinción obligatoria:**
> - **Pruebas automatizadas:** demuestran que los casos probados se comportan como se espera.
> - **Cobertura de código:** porcentaje de código ejecutado durante las pruebas (JaCoCo y Vitest V8, ver §5). **No** demuestra que un requisito esté cumplido.
> - **Cumplimiento funcional:** juicio sobre si el requisito original está satisfecho; es lo que refleja la columna «Estado».
>
> **CI de `main`:** la ejecución por `push` tras la fusión del PR #5 (run `49371948873`, commit `9227e35`) **falló** en `reports-service` (276/277): `ListenerPostgreSqlOutageProtectionIntegrationTest.casoE_ciclosMultiplesCaidaYRecuperacion` (línea 445). El árbol de `9227e35` es idéntico al del PR #5, que aprobó 277/277 en `reports-service`. La causa **no está verificada**; la hipótesis es una prueba dependiente de tiempos.
>
> **Actualización tras el PR #6:** la CI del PR #6 (run `49426663098`) y la ejecución por `push` a `main` sobre `cf860d8` (run `49427533206`) aprobaron los 5 jobs con **1259/1259** pruebas, con las mismas cifras por componente que CI-5. La CI de `main` consta hoy como aprobada; el fallo de la run `49371948873` es una ejecución distinta y sigue **sin explicar**.

---

## 3. Matriz de trazabilidad (60 requisitos)

### 3.1. Requisitos funcionales (`RF-01..RF-40`)

| ID | Requisito (resumen) | Diseño / componente | Implementación en `main` | Verificación | Evidencia | Estado |
|---|---|---|---|---|---|---|
| RF-01 | Inicio y cierre de sesión | JWT RS256 + JWKS; *refresh* rotativo | `AuthController`, `TokenServiceImpl`, `JwksController` | `AuthControllerTest`, `TokenServiceTest`, `JwksControllerTest`, `IdentityGatewayJudicialAuthenticationE2eTest` | CI-5 | Verificado |
| RF-02 | Registrar, modificar, activar y desactivar cuentas | Gestión IAM | `UserController` (`POST`, `PUT /{id}`, `PATCH /{id}/status`) | `UserControllerTest` (`createUserWithPermissionReturns201`, `updateUserReturns200`, `updateUserStatusReturns200`), `UserServiceTest` | CI-5 | Verificado |
| RF-03 | Asignar roles y permisos | RBAC en `identity_db`; tabla `rol_permiso` | El administrador asigna **roles a usuarios** (`UserController`, `PUT /api/v1/users/{id}/roles`). **No** existe gestión administrativa de permisos por rol: la relación `rol_permiso` se fija en las migraciones `V1`, `V2`, `V4`, `V5`, `V6` y `V9`, y `RoleController` solo **lista** roles y permisos (`GET /roles`, `GET /permissions`) | `UserControllerTest` (`adminAssignsRoles`, `userWithOnlyUsuarioModificarGets403OnAssignRoles`), `UserServiceTest` | CI-5 | **Parcial** |
| RF-04 | Recuperación segura de credenciales | Token efímero de 15 min + límite en Redis | `PasswordRecoveryController`, `PasswordRecoveryRateLimitServiceImpl` | `PasswordRecoveryServiceTest`, `PasswordRecoveryControllerTest`, `PasswordRecoveryPostgresRedisIntegrationTest` | CI-5 | Verificado |
| RF-05 | Restringir funciones según el rol | `@PreAuthorize` y guardas de ruta en frontend | Controladores, `SecurityConfig`, `ProtectedRoute.tsx` | `JudicialControllersRbacSecurityTest`, `ExpedienteReportControllerSecurityTest`, `ProtectedRoute.test.tsx`, `ActuatorSecurityIntegrationTest` (identity y judicial) | CI-5 | Verificado |
| RF-06 | Registrar beneficiarios | Agregado `beneficiario` (`V1`) | `BeneficiarioController` (`POST /api/v1/beneficiarios`) | `BeneficiarioServiceTest`, `BeneficiarioVinculacionPostgresIntegrationTest` | CI-5 | Verificado |
| RF-07 | Actualizar datos de beneficiarios | — | `BeneficiarioService` solo expone `registrar` y `buscarPorId`; la vinculación y corrección de usuario no actualiza los datos del beneficiario | — | INSP | **Pendiente** |
| RF-08 | Asociar beneficiario con expedientes | `beneficiario_expediente` | `AsociacionController` (`POST /api/v1/asociaciones`) | `AsociacionServiceTest`, `AsociacionRevocacionCuatroOjosPostgresIntegrationTest` | CI-5 | Verificado |
| RF-09 | Consultar expedientes asociados a un beneficiario | Portal del beneficiario | `MisConsultasBeneficiarioController` (`GET /mis-expedientes`, `/mis-expedientes/{id}`) | `MisConsultasBeneficiarioPostgresIntegrationTest`, `MisConsultasBeneficiarioSecurityTest` | CI-5 | Verificado |
| RF-10 | Restringir acceso por identidad del beneficiario | Titularidad desde el `sub` del JWT | `PortalBeneficiarioConsultaService` | `MisConsultasBeneficiarioSecurityTest`, `MisConsultasBeneficiarioPostgresIntegrationTest` (`aislamientoEntreBeneficiarios_…`), `MisConsultasBeneficiarioGatewayE2eIntegrationTest` | CI-5 | Verificado |
| RF-11 | Registrar expedientes | Agregado `expediente` | `ExpedienteController` (`POST`) | `ExpedienteControllerTest` (`registrar_retorna201Created`), `ExpedienteServiceTest` | CI-5 | Verificado |
| RF-12 | Modificar expedientes | Versionado de agregado (`V5`) | `ExpedienteController` (`PUT /{id}`) | `ExpedienteControllerTest` (`actualizar_retorna200Ok`), `FlywayV5ExpedienteRealIntegrationTest` | CI-5 | Verificado |
| RF-13 | Asociar depósitos a un expediente | FK `deposito_judicial.id_expediente` | `RegistrarDepositoRequest` (`idExpediente` obligatorio), `DepositoService` | `DepositoServiceTest` | CI-5 | Verificado |
| RF-14 | Consultar los depósitos de cada expediente | Portal con filtro por expediente | `GET /mis-depositos?idExpediente=` (solo el beneficiario, sobre sus depósitos). **No** existe un listado de depósitos por expediente para el personal | Pruebas del portal (`MisConsultasBeneficiario*`) | CI-5 | **Parcial** |
| RF-15 | Registrar depósitos | Agregado `deposito_judicial` | `DepositoController` (`POST`) | `DepositoServiceTest` | CI-5 | Verificado |
| RF-16 | Almacenar número, depositante, moneda, monto y estado | Esquema `V1` (`numero_deposito`, `depositante`, `moneda`, `monto`, `estado_deposito`) | `V1__init_judicial_schema.sql`, `DepositoJudicial` | `JpaEntityMappingTest` de `judicial-service` (`debePersistirYRecuperarLasNueveEntidades`), `PostgreSql16JpaValidationTest` | CI-5 | Verificado |
| RF-17 | Actualizar información de depósitos | Modificación mediante solicitud de cambio `MODIFICACION_DEPOSITO` (`POST /depositos/{id}/versiones` retirado con `410`) | `SolicitudCambioService`, `DepositoVersion`. `DepositoSolicitudPayloadValidator` solo admite campos descriptivos (`organoJurisdiccional`, `secretario`, `demandante`, `demandado`, `motivoDeposito`, `motivoCambio`); `monto`, `moneda`, `depositante`, `numeroDeposito`, `fechaEmision` y `estadoDeposito` **no** pueden modificarse | `SolicitudCambioModificacionDepositoAprobacionPostgresIntegrationTest` (`flujoE2eAprobacionAdminTriEstadoDepositoIntactoYOutbox`): aprueba la modificación de campos descriptivos y rechaza con `422` los campos financieros y el estado | CI-5 | **Parcial** |
| RF-18 | Registrar observaciones de cada depósito | Columna `deposito_judicial.observacion` (`V1`); observaciones del validador en la solicitud (`solicitud_cambio.motivo_observacion`, `V1`; seguimiento de validadores observadores, `V7`) | La columna existe, pero **no** se expone en `RegistrarDepositoRequest`; solo se registran observaciones sobre solicitudes de cambio (`POST /solicitudes-cambio/{id}/observar`) | `SolicitudCambioServiceTest` | CI-5 | **Parcial** |
| RF-19 | Impedir publicar información no validada | Acreditación de publicación ligada a una solicitud `APROBADA` | `PortalBeneficiarioConsultaService`, restricción `V10` | `MisConsultasBeneficiarioPostgresIntegrationTest` (`…exclusionNullYNoValidados`, `…ExclusionVersionSinSolicitudPropia`), `PortalBeneficiarioConsultaServiceTest`, `FlywayV10AltaDepositoConstraintPostgresIntegrationTest` | CI-5 | Verificado |
| RF-20 | Consultar depósitos por número de expediente y beneficiario | Portal con filtros | El beneficiario filtra sus depósitos por `idExpediente` (identificador interno) y estado; **no** existe consulta por número de expediente ni consulta del personal por beneficiario | Pruebas del portal | CI-5 | **Parcial** |
| RF-21 | Enviar cambios a validación | Solicitud de cambio | `SolicitudCambioController` (`POST`) | `SolicitudCambioServiceTest`, `SolicitudCambio*PostgresIntegrationTest` | CI-5 | Verificado |
| RF-22 | Aprobar u observar cambios | Cuatro ojos | `SolicitudCambioController` (`/aprobar`, `/observar`, `/rechazar`), `SolicitudesValidacionPanel.tsx` | `SolicitudCambioDepositoValidacionPostgresIntegrationTest`, `SolicitudesValidacionPanel.test.tsx` | CI-5 | Verificado |
| RF-23 | Publicar cambios solo tras su aprobación | Cuatro ojos + `V10` | `SolicitudCambioService`, `PortalBeneficiarioConsultaService` | `SolicitudCambioAltaDepositoAprobacionPostgresIntegrationTest`, `FlywayV10AltaDepositoConstraintPostgresIntegrationTest` | CI-5 | Verificado |
| RF-24 | Registrar fecha y hora de cada actualización | `fecha_registro`, `fecha_validacion` (`solicitud_cambio`), `fecha_cambio` (`historial_deposito`), `actualizado_en` (`expediente`, `deposito_judicial`) | Columnas con marca temporal definidas en `V1`, con valor por defecto en la BD; `@PreUpdate` actualiza `actualizado_en` en `Expediente`, `DepositoJudicial` y `Beneficiario` | Solo se comprueba expresamente la fecha de **validación**: `SolicitudCambioServiceTest` (`aprobar_validadorDiferente_apruebaExitosamente`, unitaria: `fechaValidacion` no nula) y `AsociacionRevocacionCuatroOjosPostgresIntegrationTest` (`dosValidadoresConcurrentesSoloUnoApruebaYReintentoEsIdempotente`). **No** hay prueba que compruebe la marca temporal de cada actualización (por ejemplo, de expedientes o del registro de depósitos) | CI-5 | **Parcial** |
| RF-25 | Identificar a quien registró y a quien validó | `id_usuario_registra` / `id_usuario_valida` + `CHECK` de cuatro ojos | `V1`, `SolicitudCambioService` | `JudicialIdentityAttributionIntegrationTest`, `SolicitudCambioServiceTest` | CI-5 | Verificado |
| RF-26 | Conservar historial de estados de cada depósito | `historial_deposito` (append-only) y matriz de transiciones `EstadoDeposito.puedeTransicionarHacia` | `V1`; `DepositoService` y `SolicitudCambioService` insertan registros en `historial_deposito`; consultable en `MisConsultasBeneficiarioController` (`/mis-depositos/{id}/historial`). **Ningún flujo aplica transiciones de estado:** `MODIFICACION_DEPOSITO` rechaza `estadoDeposito`, y al aprobar una `ANULACION_DEPOSITO` la solicitud pasa a `APROBADA` pero el depósito **no** pasa a `ANULADO` | `SolicitudCambioModificacionDepositoAprobacionPostgresIntegrationTest` (`flujoE2eAprobacionAdminTriEstadoDepositoIntactoYOutbox`: el historial registra `OBSERVADO` → `OBSERVADO`), `MisConsultasBeneficiarioPostgresIntegrationTest`. Ninguna prueba aprueba una anulación | CI-5 | **Parcial** |
| RF-27 | Mostrar la fecha de la última verificación | `DepositoVerificacionCard.tsx` | `PortalBeneficiarioConsultaService` documenta que **ningún flujo de producción acredita `fecha_ultima_verificacion`** y devuelve `verificado=false` y `fechaUltimaVerificacion=null` | `PortalBeneficiarioConsultaServiceTest` (prueba unitaria, `altaDepositoAprobada_acreditaVersionUnicaYNoFalseaVerificacion`) comprueba que no se falsea la verificación, no que se muestre una fecha | INSP | **Pendiente** |
| RF-28 | Reporte PDF informativo por expediente | [ADR-015](../decisiones/ADR-015-generacion-reportes-depositos-judicial-service.md) | `MisDepositosReporteController` (`GET /mis-expedientes/{id}/reporte-pdf`), `PdfReportGenerator` | `PdfReportGeneratorTest`, `MisDepositosReporteSecurityTest` | CI-5 | Verificado |
| RF-29 | Reporte consolidado de expedientes autorizados | ADR-015 | `GET /mis-depositos/reporte-pdf`, `DepositoReporteService` | `PdfReportGeneratorTest`, `MisDepositosReporteSecurityTest` | CI-5 | Verificado |
| RF-30 | Incluir depósitos, estados e historial en los reportes | ADR-015 | `ReporteDepositoItem` incluye datos del depósito y `estado`; **no** incluye el historial de estados | `PdfReportGeneratorTest` (`generarPdf_conDepositos_…`) | CI-5 | **Parcial** |
| RF-31 | Identificar los reportes como no oficiales | Marca de agua (ADR-015) | `PdfReportGenerator` con `ReportePdfManifest.MARCA_AGUA` («REPORTE INFORMATIVO SIN VALOR DE CONSTANCIA OFICIAL…») | `PdfReportGeneratorTest` (`generarPdf_multipaginaMarcaDeAguaEnTodasLasPaginas`, `generarPdf_errorMarcaAgua_noDevuelvePdfParcial`) | CI-5 | Verificado |
| RF-32 | Solicitar constancia oficial | — | Solo existe el permiso `CONSTANCIA_SOLICITAR` (`identity_db` `V6`); sin endpoints ni interfaz | — | INSP | **Pendiente** |
| RF-33 | Revisar y gestionar solicitudes de constancias | — | No implementado | — | INSP | **Pendiente** |
| RF-34 | Registrar constancias oficiales emitidas | — | No implementado | — | INSP | **Pendiente** |
| RF-35 | Notificar al beneficiario | — | Solo se aprovisiona `notifications_db`; no existe `notifications-service` | — | INSP | **Pendiente** |
| RF-36 | Notificar al personal con cambios pendientes | — | No implementado (la bandeja `/pendientes` es una consulta, no una notificación) | — | INSP | **Pendiente** |
| RF-37 | Registrar notificaciones y su estado de entrega | — | No implementado | — | INSP | **Pendiente** |
| RF-38 | Registrar operaciones relevantes | Auditoría por servicio | `AuditoriaJudicialService` (usado por los servicios de expediente, depósito, beneficiario y asociación), `auditoria_identity`, `auditoria_reporte_descarga` | `AuthenticationAuditPostgresRedisIntegrationTest` (`fullAuthLifecycleAuditsEventsWithoutExposingSecrets`: `LOGIN_EXITOSO`, `LOGOUT_EXITOSO`, `LOGIN_FALLIDO`…, en `auditoria_identity`), `SolicitudCambioModificacionDepositoAprobacionPostgresIntegrationTest` (`flujoE2eAprobacionAdminTriEstadoDepositoIntactoYOutbox`: filas `DEPOSITO_VERSIONADO` y `SOLICITUD_APROBADA` en `auditoria_judicial`), `BeneficiarioVinculacionPostgresIntegrationTest`; `AsociacionServiceTest` y `BeneficiarioServiceTest` (unitarias) | CI-5 | Verificado |
| RF-39 | Historial de modificaciones de depósitos y expedientes | **Depósitos:** `deposito_version` (una versión inmutable por cambio aprobado) e `historial_deposito`. **Expedientes:** eventos versionados (`version_agregado`, `V5`) proyectados en `reports-service` | Depósitos: `DepositoVersion`, consultable en `GET /api/v1/depositos/{id}/versiones`. Expedientes: `ExpedienteService` audita `EXPEDIENTE_ACTUALIZADO` (detalle `{"versionAgregado": n}`) y publica cada versión por Outbox; `reports-service` la proyecta y la expone en `GET /api/v1/reports/expedientes/{expedienteId}/timeline` (`REPORTE_CONSULTAR`), con una instantánea por versión (`ExpedienteVersionDto`), **sin** identificar quién hizo el cambio. Esa proyección depende del consumidor AMQP, **desactivado por defecto** (`app.rabbitmq.listener.enabled:false`) | Depósitos: `DepositoVersionesHistorialPostgresIntegrationTest`, `SolicitudCambioModificacionDepositoAprobacionPostgresIntegrationTest`. Expedientes: `ReportsHttpProjectionEndToEndIntegrationTest` (`test01_consultarTimelineExitosoPostgresV8`), `V8ConsultasReportesPostgreSqlIntegrationTest` (`test12_gapsAusenciaDeVersionInicial`), con el consumidor activado en la prueba | CI-5 | **Parcial** |
| RF-40 | Consultar registros de auditoría (administrador) | Consulta de auditoría IAM | `AuditController` (`GET /api/v1/audit/events`, solo `auditoria_identity`); la auditoría judicial **no** es consultable vía API | `AuditControllerTest`, `AuditQueryPostgresIntegrationTest` | CI-5 | **Parcial** |

### 3.2. Requisitos no funcionales (`RNF-01..RNF-20`)

| ID | Requisito (resumen) | Diseño / componente | Implementación en `main` | Verificación | Evidencia | Estado |
|---|---|---|---|---|---|---|
| RNF-01 | Credenciales con almacenamiento y autenticación seguros | Argon2id + JWT RS256 | `PasswordEncoderConfig`, `TokenServiceImpl` | `PasswordEncoderConfigTest`, `TokenServiceTest` | CI-5 | Verificado |
| RNF-02 | Comunicación HTTPS | — | Sin TLS configurado en servicios ni en `frontend/nginx.conf`; sin despliegue con dominio | — | INSP | **Pendiente** |
| RNF-03 | Control de acceso por roles y permisos | RBAC | Igual que RF-05; Actuator restringido a `ADMINISTRADOR` (M2) | `JudicialControllersRbacSecurityTest`, `ActuatorSecurityIntegrationTest` (identity y judicial) | CI-5 | Verificado |
| RNF-04 | Impedir acceso a datos de terceros | Titularidad por `sub` del JWT; saneamiento de cabeceras en el gateway | `PortalBeneficiarioConsultaService`, `UntrustedIdentityHeadersGlobalFilter` | `MisConsultasBeneficiarioPostgresIntegrationTest`, `GatewayHeaderAndCorrelationIntegrationTest` | CI-5 | Verificado |
| RNF-05 | Bitácora de auditoría protegida | Inmutabilidad en BD: *triggers* de `auditoria_judicial`, `deposito_version` e `historial_deposito` (`judicial` `V1`), protección de `auditoria_reporte_descarga` (`V12`; `V13` no protege la tabla: valida durante la migración que el rol `judicial_app` no sea superusuario ni pueda asumir otros roles), endurecimiento de `auditoria_identity` (`identity` `V7`, `V8`) | Migraciones Flyway | `PostgreSql16RealIntegrationTest` (`test04_inmutabilidadHistorialAuditoriaYMaestras`) y `BeneficiarioVinculacionPostgresIntegrationTest` (`correccionDesvinculacionEInmutabilidadAuditoria`) intentan `UPDATE`/`DELETE` sobre `auditoria_judicial`; `FlywayV6V7IamClosurePostgresIntegrationTest` (tabla `auditoria_identity`); `AuditoriaReporteV12PostgresIntegrationTest` (tabla `auditoria_reporte_descarga`) | CI-5 | Verificado |
| RNF-06 | Consultas habituales ≤ 3 s bajo carga de referencia | — | Scripts `performance/k6/*.js` | Carga local de 20 VUs, p95 33,7 ms, con un único token y dos endpoints, en un árbol con cambios no publicados (§15.3); de 5 a 100 VUs en un entorno aislado construido desde `main` `cf860d8`, p95 de 35,9 a 50,5 ms y 0 errores, con un único token, un expediente, un depósito y cuatro endpoints de lectura (§15.6). Sin carga de referencia formal ni ejecución en infraestructura representativa (`TASK-64K` `NO APTO`); 100 VUs no equivalen a 100 usuarios reales | LOCAL | **Parcial** |
| RNF-07 | Optimizar consultas (índices, paginación, consultas eficientes) | Índices en migraciones, `PageResponse` | Migraciones Flyway, controladores paginados | `SolicitudCambioPaginacionRepositoryTest`, `MisConsultasBeneficiarioPostgresIntegrationTest` (`paginacionOrdenamientoYConcurrenciaLecturaVsAprobacion`), `PortalBeneficiarioConsultaServiceTest` (prueba unitaria, `listarMisDepositos_paginacionExactaConExclusionDeVersionNoAcreditada`), `FlywayV8PartialIndexPostgresIntegrationTest` | CI-5 | Verificado |
| RNF-08 | Disponibilidad en el horario de servicio | — | Sin despliegue productivo ni monitorización | — | — | **Pendiente** |
| RNF-09 | Escalar instancias del backend sin cambiar la lógica | Servicios sin estado, `FOR UPDATE SKIP LOCKED`, *leases* con *fencing* | `OutboxPublisherService`, `LeaseFencingRepository` | Concurrencia probada en un solo proceso (`AdvisoryLocksConcurrencyIntegrationTest`, `FencingAndLeaseIntegrationTest`); **sin** prueba con varias réplicas | CI-5 | **Parcial** |
| RNF-10 | BD optimizable (índices, conexiones controladas, crecimiento) | Índices, pool Hikari, partición de `inbox_recepcion_amqp` | Migraciones, `application.yml` / `application-prod.yml` | Sin pruebas de capacidad de la BD | INSP | **Parcial** |
| RNF-11 | Interfaz intuitiva para beneficiarios | Portal del beneficiario | `frontend/src/pages/portal/*` | Pruebas de comportamiento en JSDOM (`Portal*.test.tsx`); **sin** evaluación de usabilidad con usuarios | CI-5 | **Parcial** |
| RNF-12 | Adaptación a computadoras, tabletas y móviles | CSS adaptable | `@media` en `frontend/src/styles/index.css` | `HeaderLogoResponsive.test.tsx` (solo cabecera); sin pruebas en dispositivos reales | CI-5 | **Parcial** |
| RNF-13 | Validar datos de entrada | Bean Validation, restricciones SQL, `GlobalExceptionHandler` | DTOs `@Valid`, `CHECK`/`UNIQUE` en migraciones | Respuestas `400`/`409` en `JudicialControllersRbacSecurityTest`, `UserControllerTest` (`invalidRequestBodyReturns400`, `duplicateUserReturns409`), `DepositoSolicitudPayloadValidatorTest` | CI-5 | Verificado |
| RNF-14 | No mostrar cambios pendientes como confirmados | Igual que RF-19 | `PortalBeneficiarioConsultaService` | Igual que RF-19 | CI-5 | Verificado |
| RNF-15 | Arquitectura modular | API Gateway + 3 servicios de dominio (4 módulos Maven independientes) + SPA | `services/*`, `frontend/` | Inspección estructural (sin prueba automatizada) | INSP | Verificado |
| RNF-16 | Copias de seguridad y recuperación | — | No implementado | — | — | **Pendiente** |
| RNF-17 | Funcionar en navegadores modernos | — | Sin configuración ni pruebas de compatibilidad de navegadores | Las pruebas Vitest usan JSDOM, no navegadores reales | — | **Pendiente** |
| RNF-18 | Despliegue en contenedores con CI/CD | `Dockerfile.backend`, `frontend/Dockerfile`, `ci.yml` | La CI construye imágenes sin publicarlas; **sin CD** | Jobs de CI (`docker build`) | CI-5 | **Parcial** |
| RNF-19 | Pruebas unitarias, de integración y E2E | Pirámide de pruebas | Unitarias e integración (Testcontainers); E2E de servicios (`*E2eTest`, `OutboxToRabbitMqToInboxEndToEndIntegrationTest`); cobertura JaCoCo/Vitest (M1) | CI-5: 1259/1259 (también en la run `49427533206` de `main`); pruebas E2E y de integración de servicios: 98/98 (E2E-S). **Sin** E2E en navegador real (`PortalBeneficiarioE2E.test.tsx` usa JSDOM). El fallo de la run `49371948873` sigue sin explicar (§2) | CI-5, E2E-S | **Parcial** |
| RNF-20 | Pruebas de carga con distintas cantidades de usuarios | Scripts k6 | `performance/k6/{smoke,load,stress}.js` | Cargas locales de 5 a 20 VUs (§15.3) y de 5, 10, 25, 50 y 100 VUs sintéticos en un entorno aislado de `cf860d8` (§15.6); `TASK-64K` `NO APTO` | LOCAL | **Parcial** |

### 3.3. Totales reconciliados

| Estado | RF (40) | RNF (20) | Total (60) |
|---|---|---|---|
| **Verificado** | 22 | 8 | **30** |
| **Parcial** | 10 (RF-03, 14, 17, 18, 20, 24, 26, 30, 39, 40) | 8 (RNF-06, 09, 10, 11, 12, 18, 19, 20) | **18** |
| **Pendiente** | 8 (RF-07, 27, 32–37) | 4 (RNF-02, 08, 16, 17) | **12** |
| **Total** | 40 | 20 | **60** |

`RNF-15` se considera verificado únicamente por inspección estructural (INSP). Los demás requisitos verificados se apoyan en pruebas automatizadas aprobadas en CI-5.

---

## 4. Capacidades del SDD (`CAP-xx`) y su relación con los requisitos originales

Las capacidades listadas antes en [01 §3](./01-arquitectura-sistema-y-sdd.md) como `RF-01..RF-05` y `RNF-01..RNF-03` se renombran así:

| Capacidad | Antes | Descripción | Requisitos originales relacionados |
|---|---|---|---|
| `CAP-01` | RF-01 | Autenticación JWT RS256, *refresh* con detección de compromiso, *logout* | RF-01, RNF-01 |
| `CAP-02` | RF-02 | Protección anti-fuerza bruta y límite de recuperación (Redis) | RF-04, RNF-01 |
| `CAP-03` | RF-03 | Gestión de expedientes, depósitos, beneficiarios, asociaciones y cuatro ojos | RF-06, RF-08, RF-11..RF-13, RF-15..RF-17, RF-21..RF-26 |
| `CAP-04` | RF-04 | Portal del beneficiario, PDF informativo y bandeja `/pendientes` | RF-09, RF-10, RF-14, RF-19, RF-20, RF-22, RF-26, RF-28..RF-31, RNF-04, RNF-14 |
| `CAP-05` | RF-05 | Proyección asíncrona Outbox → RabbitMQ → Inbox en `reports-service` | Decisión de diseño propia; sin requisito original directo. Apoya RNF-09 y RNF-15 |
| `CAP-06` | RNF-01 | Aislamiento de datos por servicio | RNF-15 |
| `CAP-07` | RNF-02 | Validación JWT en el gateway y saneamiento de cabeceras | RNF-03, RNF-04 |
| `CAP-08` | RNF-03 | Observabilidad y caché | Relacionada con RNF-07 y RNF-08, sin cubrirlos (parcial/planificada) |

---

## 5. Cobertura de código (informativa)

Medida en la CI del PR #5 (run `49370934381`) con JaCoCo 0.8.16 y Vitest Coverage V8, introducidos en M1 (PR #4), **sin umbrales obligatorios**:

| Componente | Clases / alcance | Líneas | Ramas |
|---|---|---|---|
| `api-gateway` | 8 clases | 81,1 % | 65,2 % |
| `identity-service` | 74 clases | 86,5 % | 62,5 % |
| `judicial-service` | 135 clases | 88,5 % | 65,0 % |
| `reports-service` | 51 clases | 82,8 % | 66,0 % |
| Frontend | `src/**/*.{ts,tsx}` | 81,4 % | 74,8 % |

Los porcentajes de los servicios Java se calculan con los contadores de la fila «Total» del informe HTML de JaCoCo (`coverage-<servicio>/index.html`). El HTML no muestra el porcentaje de líneas, y el de ramas lo muestra entero y redondeado hacia abajo (por ejemplo, ramas de `reports-service`: 65 % en pantalla; 343/520 = 65,96 %). Los del frontend proceden de `coverage-frontend/index.html` (líneas 1682/2067 = 81,37 %; ramas 1682/2250 = 74,75 %). En `reports-service`, los contadores del informe HTML dan 241 líneas sin cubrir de 1.405 (82,8 %); sumar las filas por clase de `jacoco.csv` da 1.407 líneas (82,9 %), porque ese CSV desglosa por clase y no coincide exactamente con el total por archivo. Se usa el valor del informe HTML. JaCoCo omite por diseño las interfaces sin código ejecutable. Estos porcentajes indican qué código ejercitan las pruebas; **no** equivalen al cumplimiento de los requisitos de §3.

---

## 6. Elementos documentados pero no publicados en `main`

No forman parte de la evidencia de esta matriz:
- Migraciones `V14` y `V15` de `judicial_db` (`main` llega hasta `V13`).
- Perfil `k6` en los servicios: `K6BeneficiarioSinteticoController`, `K6JudicialEnvironmentGuard`, `K6EnvironmentGuard`, `K6IdentityBootstrapRunner`, `RegistrarBeneficiarioSinteticoRequest` y `BeneficiarioService.registrarSintetico()`. Su diseño consta en [ADR-016](./decisions/ADR-016-identificador-sintetico-beneficiario-k6.md).
- `compose.k6.yaml`, `compose.dev.yaml`, `launcher.py`, `launcher-policy.json` y las pruebas Python/Node del lanzador k6. En `main` solo están `performance/k6/*.js` y `performance/k6/README.md`.

---

## 7. Diseño original (previo al desarrollo) frente a lo construido

Clasificación: **Implementado** (existe en `main` como se diseñó), **Modificado** (existe con un diseño distinto), **Parcial** (solo una parte) o **No implementado**. La comparación se hace contra el texto del documento original; los diagramas que solo están como imagen no se comparan elemento a elemento, y así se indica.

### 7.1. Arquitectura, componentes e integración

| Artefacto original | Diseño original | Construido en `main` | Clasificación |
|---|---|---|---|
| `DC-01` Arquitectura de microservicios | Cuatro servicios: Identidad, Judicial, Reportes (PDF y gestión documental) y Notificaciones, tras un API Gateway | `identity-service`, `judicial-service`, `reports-service` y `api-gateway`. La generación de PDF se trasladó a `judicial-service` ([ADR-015](../decisiones/ADR-015-generacion-reportes-depositos-judicial-service.md)); `reports-service` proyecta eventos de trazabilidad. No hay servicio de notificaciones | Modificado |
| `DC-02` Componentes del Servicio Judicial | Beneficiarios, expedientes, depósitos y validaciones | Existen esos dominios; no se comparó componente por componente con el diagrama | Implementado (a nivel de servicio) |
| `DC-03` Componentes del Servicio de Identidad | Autenticación, usuarios, roles, permisos, tokens y *hash* | Existen, salvo la gestión administrativa de permisos por rol (ver RF-03) | Parcial |
| `DC-04` Componentes de Reportes | Generación de PDF y gestión documental | `reports-service` no genera PDF ni gestiona documentos; consume eventos (Outbox → RabbitMQ → Inbox) | Modificado |
| `DC-05` Componentes de Notificaciones | Envío y seguimiento de notificaciones | Solo se aprovisiona `notifications_db` | No implementado |
| `DC-06` Frontend web | SPA | React 19 + TypeScript + Vite | Implementado |
| `DC-07` API Gateway | Nginx o Spring Cloud Gateway | Spring Cloud Gateway (WebFlux) | Implementado |
| `DI-01` Comunicación entre microservicios | Identity emite el JWT; Reports pide datos a Judicial para generar el PDF; Judicial publica en RabbitMQ los cambios validados y Notifications los consume; ningún servicio consulta la base de datos de otro | Se mantiene la separación de bases de datos y la emisión del JWT. Judicial publica eventos mediante Outbox transaccional, *publisher confirms*, DLX/DLQ e Inbox idempotente, pero los consume `reports-service` para trazabilidad; el PDF lo genera `judicial-service` | Modificado |
| `DI-02` Publicación de cambios y notificaciones | Judicial publica el evento y Notificaciones avisa al beneficiario | Se publican los eventos; no hay consumidor de notificaciones | Parcial |
| Tecnologías propuestas | React + TS, Nginx o Spring Cloud Gateway, Spring Boot o NestJS, Docker, Docker Compose, PostgreSQL, Redis, RabbitMQ, PDF, Cloudflare, DNS, k6, GitHub Actions | Todas salvo Cloudflare y DNS. Redis solo se usa en `identity-service`; los scripts k6 están publicados, pero sus ejecuciones son locales; GitHub Actions solo hace CI (sin CD) | Parcial |

### 7.2. Despliegue e infraestructura

| Artefacto original | Diseño original | Construido en `main` | Clasificación |
|---|---|---|---|
| `DD-01` Despliegue general | Frontend, gateway con balanceador, microservicios e infraestructura | Solo `compose.yaml` local (PostgreSQL, Redis, RabbitMQ) e imágenes Docker no publicadas | Parcial |
| `DD-02` Entornos de desarrollo, pruebas y producción | Tres entornos y flujo CI/CD con despliegue a *testing* y producción | Desarrollo local y CI en GitHub Actions; no existen entornos de *testing* ni de producción ni CD | Parcial |
| `DD-03` Despliegue y escalabilidad de microservicios | Varias instancias por servicio tras balanceador | Diseño sin estado preparado para réplicas; sin réplicas ni balanceador desplegados (RNF-09) | Parcial |
| `DD-04` Base de datos, caché y mensajería | PostgreSQL, Redis y RabbitMQ | Una instancia PostgreSQL 16 con 3 bases lógicas, Redis 7 (solo `identity-service`) y RabbitMQ 3 en `compose.yaml` | Parcial |
| `DD-05` Dominio, DNS, HTTPS y CDN | Dominio, DNS, HTTPS y CDN | Nada desplegado (RNF-02) | No implementado |
| `DD-06` Seguridad y autenticación | Contraseña verificada por *hash*, JWT firmado con los datos de autorización y validación del acceso a funciones y expedientes autorizados | Argon2id, JWT RS256/JWKS, RBAC, titularidad por `sub` y saneamiento de cabeceras. El transporte HTTPS no está desplegado (ver `DD-05`) | Implementado (salvo HTTPS) |
| `DD-07` Monitoreo, registro y observabilidad | Prometheus para métricas, Grafana para tableros y registro centralizado | `/actuator/health` y `/actuator/prometheus` (restringido a `ADMINISTRADOR`); sin Prometheus, Grafana, Loki ni OpenTelemetry desplegados | Parcial |

### 7.3. Procesos, estados y secuencias

| Artefacto original | Diseño original | Construido en `main` | Clasificación |
|---|---|---|---|
| Reglas de negocio y flujo de validación (§4–§5) | Los cambios se validan antes de publicarse | Cuatro ojos con `solicitud_cambio`, restricción `chk_solicitud_cuatro_ojos` y publicación solo tras `APROBADA` | Implementado |
| `DA-02` / `DS-02` Registro de depósitos | Registro por personal autorizado | Alta únicamente mediante solicitud de cambio `ALTA_DEPOSITO` (`POST /api/v1/solicitudes-cambio`) aprobada con cuatro ojos; el alta directa `POST /api/v1/depositos` está retirada y responde `410 Gone` (TASK-77F); el portal solo muestra depósitos con un alta aprobada | Modificado (el alta publicable requiere aprobación) |
| `DA-03` / `DS-03` Actualización y validación | Modificación pendiente de validación y aprobación; el ejemplo original cambia el monto de S/ 1.500 a S/ 1.800 | Solicitud de cambio (`MODIFICACION_DEPOSITO`) con aprobación, observación y rechazo, limitada a campos descriptivos: el monto, la moneda, el depositante y el estado **no** se pueden modificar (ver RF-17), así que el ejemplo original no es posible | Modificado |
| `DA-04` / `DS-04` Reportes PDF | Servicio de Reportes; tablas `reporte_informativo` y `reporte_expediente` | PDF en memoria en `judicial-service`, sin almacenar el documento; solo se audita la descarga (`auditoria_reporte_descarga`) | Modificado |
| `DA-05` / `DS-05` Constancias oficiales | Solicitud y gestión de constancias | Solo el permiso `CONSTANCIA_SOLICITAR` | No implementado |
| `DA-06` / `DS-06` Usuarios, roles y permisos | Gestión de usuarios, roles y permisos | Usuarios y asignación de roles; permisos por rol fijados en migraciones | Parcial |
| `DS-01` Consulta de depósitos | Frontend → Gateway → Identidad → Judicial | El gateway valida el JWT localmente con JWKS (sin llamada síncrona a Identidad en cada consulta) y `judicial-service` aplica la titularidad | Modificado |
| `DE-01` Ciclo de vida del depósito | Estados desde pendiente de actuación hasta cobro total; el propio documento exige validarlos institucionalmente antes de implementarlos | `chk_deposito_estado`: `PENDIENTE_PROVEIDO`, `DISPONIBLE_COBRO`, `COBRADO_TOTAL`, `OBSERVADO`, `ANULADO`. Existe la matriz de transiciones `EstadoDeposito.puedeTransicionarHacia`, pero **ningún flujo aplica transiciones**: la anulación aprobada no pasa el depósito a `ANULADO` (ver RF-26). El diagrama original es una imagen y no se comparó estado por estado; no hay validación institucional documentada | Parcial |
| `DE-02` Solicitud de cambio | Pendiente, En revisión, Observada, Aprobada, Publicada, Rechazada | `PENDIENTE`, `APROBADA`, `OBSERVADA`, `RECHAZADA`; no existen `EN_REVISION` ni `PUBLICADA` (la publicación ocurre al aprobar) | Modificado |
| `DE-03` Solicitud de constancia | Estados de la constancia | — | No implementado |
| `DE-04` Notificación | Estados de la notificación | — | No implementado |

### 7.4. Modelo de datos (diagrama de clases, modelo entidad-relación y diccionario)

| Tabla del diccionario original | Construido en `main` | Clasificación |
|---|---|---|
| `usuario`, `rol`, `permiso`, `usuario_rol`, `rol_permiso` | En `identity_db` | Implementado |
| `beneficiario`, `expediente`, `beneficiario_expediente`, `deposito_judicial`, `solicitud_cambio`, `historial_deposito` | En `judicial_db` | Implementado |
| `auditoria` | Dividida en `auditoria_identity` (`identity_db`) y `auditoria_judicial` (`judicial_db`), con vista de compatibilidad `auditoria` en `judicial_db` | Modificado |
| `reporte_informativo`, `reporte_expediente` | No existen; el PDF se genera bajo demanda y solo se registra la descarga en `auditoria_reporte_descarga` | Modificado |
| `solicitud_constancia`, `notificacion` | No existen | No implementado |
| *(sin equivalente en el diseño original)* | `deposito_version`, `outbox_event`, `mensaje_consumido`, `refresh_token`, `password_reset_token`, `auditoria_reporte_descarga` y el esquema `reports` | Añadido durante la implementación |
| Base de datos | Una base de datos lógica por servicio (`identity_db`, `judicial_db`, `reports_db`) en una única instancia PostgreSQL 16 local | Modificado |

### 7.5. Módulos, casos de uso y pruebas

La tabla original «Trazabilidad de los módulos con las pruebas» agrupa los RF en 8 módulos; los diagramas de casos de uso `CU-01..CU-07` siguen la misma división. El estado de cada módulo resulta de §3; los casos de uso individuales `CU-08..CU-40` **no** se trazan uno por uno en este documento.

| Módulo original (RF, casos de uso) | Estado según §3 |
|---|---|
| Autenticación y usuarios (RF-01..RF-05, `CU-01`) | 4 verificados; RF-03 parcial |
| Beneficiarios (RF-06..RF-10, `CU-02`, `CU-07`) | 4 verificados; RF-07 pendiente |
| Expedientes (RF-11..RF-14, `CU-02`) | 3 verificados; RF-14 parcial |
| Depósitos (RF-15..RF-20, `CU-03`) | 3 verificados; RF-17, RF-18 y RF-20 parciales |
| Validación y seguimiento (RF-21..RF-27, `CU-04`) | 4 verificados; RF-24 y RF-26 parciales; RF-27 pendiente |
| Reportes y constancias (RF-28..RF-34, `CU-05`) | 3 verificados; RF-30 parcial; RF-32..RF-34 pendientes |
| Notificaciones (RF-35..RF-37, `CU-06`) | 3 pendientes |
| Auditoría (RF-38..RF-40, `CU-06`) | 1 verificado; RF-39 y RF-40 parciales |

---

## 8. Criterios de aceptación originales

`Documento_Original_v0.docx` (§6) define 8 escenarios de aceptación. Todas las pruebas citadas pasaron en CI-5.

| # | Escenario original | Resultado esperado | Prueba en `main` | Estado |
|---|---|---|---|---|
| 1 | Registrar un beneficiario con dos expedientes | Se muestran ambos expedientes | `MisConsultasBeneficiarioGatewayE2eIntegrationTest` (`paginacionOrdenamientoErroresYCorrelacionViaGateway`): beneficiario con dos expedientes asociados, `/mis-expedientes` devuelve `totalElements = 2` | Cubierto |
| 2 | Registrar tres depósitos en un expediente | Se muestran los tres depósitos | `MisConsultasBeneficiarioPostgresIntegrationTest` (`paginacionOrdenamientoYConcurrenciaLecturaVsAprobacion`): tres altas aprobadas en un expediente, `/mis-depositos` devuelve `totalElements = 3`. Solo se comprueba desde el portal del beneficiario; el personal no dispone de listado de depósitos por expediente (RF-14) | Cubierto parcialmente |
| 3 | Registrar un cambio de estado | El cambio queda pendiente de validación | En `main`, el único cambio de estado registrable es `ANULACION_DEPOSITO` (`MODIFICACION_DEPOSITO` rechaza `estadoDeposito`). `SolicitudCambioDepositoValidacionPostgresIntegrationTest` (`validarTiposYUnicidadAbiertaViaHttp`) registra una anulación (`201`) y comprueba que una segunda solicitud simultánea sobre el mismo depósito se rechaza con `409`, pero **no** comprueba expresamente el estado `PENDIENTE` de la anulación. `PENDIENTE` sí se comprueba en altas y modificaciones (misma prueba) y en `SolicitudCambioServiceTest` (`registrar_valida_guardaEnPendiente`, unitaria, con `MODIFICACION_DEPOSITO`) | Cubierto parcialmente |
| 4 | Consultar desde la cuenta del beneficiario un cambio pendiente | No aparece como información confirmada | `MisConsultasBeneficiarioPostgresIntegrationTest` (`aislamientoEntreBeneficiarios_exclusionNullYNoValidados`, `modificacionesVersionesYExclusionVersionSinSolicitudPropia`) | Cubierto |
| 5 | Aprobar el cambio | Se publica la nueva información y se conserva el historial | `SolicitudCambioModificacionDepositoAprobacionPostgresIntegrationTest` (`flujoE2eAprobacionAdminTriEstadoDepositoIntactoYOutbox`): al aprobar una modificación de campos descriptivos, `historial_deposito` conserva dos registros. Para un cambio de estado no se cumple: aprobar una `ANULACION_DEPOSITO` no aplica el estado `ANULADO`, y ninguna prueba aprueba una anulación | Cubierto parcialmente |
| 6 | Descargar un reporte consolidado | El PDF contiene únicamente los expedientes autorizados | `MisConsultasBeneficiarioGatewayE2eIntegrationTest` (`recorridoRealCincoEndpoints_seguridadAislamientoYPersistenciaPg16`): el PDF de un beneficiario no contiene los depósitos del otro ni los de una asociación revocada | Cubierto |
| 7 | Intentar acceder a un expediente ajeno | El sistema deniega el acceso | `MisDepositosReporteSecurityTest` (`descargarReporteExpediente_expedienteNoAsignado_retorna404`); `MisConsultasBeneficiarioGatewayE2eIntegrationTest` (`recorridoRealCincoEndpoints_seguridadAislamientoYPersistenciaPg16`) | Cubierto |
| 8 | Consultar quién modificó un depósito | Se identifica al usuario, la fecha y la modificación realizada | La aprobación devuelve `idUsuarioValida` (`SolicitudCambioModificacionDepositoAprobacionPostgresIntegrationTest`, `flujoE2eAprobacionAdminTriEstadoDepositoIntactoYOutbox`). `GET /api/v1/solicitudes-cambio/deposito/{idDeposito}` solo se prueba en cuanto a autorización (`JudicialControllersRbacSecurityTest`). **No** hay prueba que consulte en una sola respuesta usuario, fecha y modificación de un depósito; `DepositoVersionResponse` no incluye el usuario | **Sin prueba que lo demuestre completo** |

**Resumen:** 4 escenarios cubiertos (1, 4, 6 y 7), 3 cubiertos parcialmente (2, 3 y 5) y 1 sin prueba que lo demuestre completo (8).
