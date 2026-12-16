# Diseño — 03 Depósitos y validación de cuatro ojos

## Visión general

El alta y los cambios de depósitos pasan siempre por `SolicitudCambioService`. El depósito real solo se crea o modifica cuando un validador **distinto** aprueba. La regla se aplica en tres capas: frontend (botón deshabilitado), servicio (`AutoaprobacionException`) y base de datos (`CHECK`).

```mermaid
stateDiagram-v2
    [*] --> PENDIENTE: personal judicial registra
    PENDIENTE --> APROBADA: validador ≠ registrador aprueba
    PENDIENTE --> OBSERVADA: validador observa (motivo)
    OBSERVADA --> PENDIENTE: registrador subsana
    PENDIENTE --> RECHAZADA: validador rechaza
    APROBADA --> [*]
    RECHAZADA --> [*]
```

```mermaid
sequenceDiagram
    actor J as Personal judicial
    actor V as Validador
    participant S as SolicitudCambioService
    participant DB as judicial_db
    J->>S: POST /solicitudes-cambio (ALTA_DEPOSITO)
    S->>DB: solicitud PENDIENTE + auditoría
    V->>S: GET /solicitudes-cambio/pendientes
    V->>S: POST /solicitudes-cambio/{id}/aprobar
    S->>S: ¿validador == registrador? → AutoaprobacionException
    S->>DB: BEGIN; SELECT … FOR UPDATE
    S->>DB: deposito_judicial + deposito_version v1 + historial_deposito
    S->>DB: auditoria_judicial + outbox_event (SOLICITUD_APROBADA)
    S->>DB: COMMIT
```

## Componentes e interfaces

| Endpoint | Authority | Notas |
|---|---|---|
| `POST /api/v1/solicitudes-cambio` | `DEPOSITO_REGISTRAR` | `DepositoSolicitudPayloadValidator` valida el payload por tipo. |
| `GET /api/v1/solicitudes-cambio/pendientes?page&size&tipoCambio` | `DEPOSITO_VALIDAR` | `PageResponse`; índice parcial de pendientes (`V8`). |
| `GET /api/v1/solicitudes-cambio/{id}`, `/{id}/actuaciones`, `/deposito/{id}` | registrar o validar | Detalle y línea de tiempo. |
| `POST /api/v1/solicitudes-cambio/{id}/aprobar` · `/observar` · `/rechazar` | `DEPOSITO_VALIDAR` | Cuatro ojos. |
| `GET /api/v1/depositos/{id}`, `/version-vigente`, `/versiones`, `/buscar` | registrar o validar | Lectura. |
| `POST /api/v1/depositos/{id}/versiones` | — | `410 Gone` (`ProblemDetail`). |

Frontend: `SolicitudesValidacionPanel.tsx` (bandeja "Cuatro Ojos" del validador) y formularios del área judicial.

## Modelo de datos

| Tabla | Rol | Protección |
|---|---|---|
| `deposito_judicial` | Estado actual | `CHECK monto > 0`, `CHECK estado_deposito IN (…)`, `numero_deposito UNIQUE` |
| `deposito_version` | Versiones inmutables | `uq_deposito_version_vigente` (una vigente), trigger de inmutabilidad |
| `solicitud_cambio` | Flujo de validación | `chk_solicitud_cuatro_ojos`, `chk_solicitud_estado`, restricciones `V9`/`V10` |
| `historial_deposito` | Historial de estados | append-only |
| `auditoria_judicial` | Bitácora | append-only |
| `outbox_event` | Eventos a publicar | misma transacción (spec 05) |

## Decisiones

| Decisión | Motivo |
|---|---|
| Alta solo por solicitud (`TASK-77F`) | Evita depósitos publicados sin validación. |
| Campos financieros no modificables | Un cambio de monto o moneda requiere anulación y nuevo alta, no una edición. |
| Regla de cuatro ojos también en la BD | Ningún error de código ni acceso directo a la BD puede saltársela. |
| `SELECT … FOR UPDATE` en la aprobación | Dos validadores concurrentes no pueden aplicar dos veces. |

## Estrategia de pruebas

- Dominio y unitarias: `DepositoDomainTest`, `SolicitudCambioDomainTest`, `DepositoServiceTest`, `SolicitudCambioServiceTest`, `DepositoSolicitudPayloadValidatorTest`, `TaskUx03SolicitudCambioReglasTest`.
- Integración PostgreSQL real: `SolicitudCambioAltaDepositoAprobacionPostgresIntegrationTest`, `SolicitudCambioModificacionDepositoAprobacionPostgresIntegrationTest`, `SolicitudCambioDepositoValidacionPostgresIntegrationTest`, `SolicitudCambioUnicidadNumeroDepositoPostgresIntegrationTest`, `DepositoVersionesHistorialPostgresIntegrationTest`, `FlywayV10AltaDepositoConstraintPostgresIntegrationTest`.
- Frontend: `SolicitudesValidacionPanel.test.tsx`. E2E Playwright: `04-validador.spec.ts` (bandeja con `DJ-2025-000197` pendiente).
