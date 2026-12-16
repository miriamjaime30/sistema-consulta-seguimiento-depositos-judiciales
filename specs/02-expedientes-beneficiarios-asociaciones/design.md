# Diseño — 02 Expedientes, beneficiarios y asociaciones

## Visión general

Todo vive en `judicial-service` (Spring Boot 3, Java 21, base `judicial_db`). Cada caso de uso es un servicio transaccional que escribe la entidad, su auditoría y, cuando corresponde, un evento en `outbox_event` en la **misma transacción**.

```mermaid
erDiagram
    EXPEDIENTE ||--o{ BENEFICIARIO_EXPEDIENTE : tiene
    BENEFICIARIO ||--o{ BENEFICIARIO_EXPEDIENTE : participa
    BENEFICIARIO_EXPEDIENTE ||--o{ SOLICITUD_CAMBIO : "revocación (4 ojos)"
    EXPEDIENTE ||--o{ DEPOSITO_JUDICIAL : contiene
    EXPEDIENTE {
      bigint id_expediente PK
      varchar numero_expediente UK
      int anio
      varchar codigo_distrito_judicial
      bigint version_agregado
    }
    BENEFICIARIO {
      bigint id_beneficiario PK
      varchar dni UK "8 dígitos (CHECK)"
      uuid id_usuario "cuenta BENEFICIARIO (opcional)"
    }
    BENEFICIARIO_EXPEDIENTE {
      bigint id_relacion PK
      varchar estado_asociacion "ACTIVO | INACTIVO | REVOCADO"
      timestamptz fecha_inicio
      timestamptz fecha_fin
    }
```

## Componentes e interfaces

| Endpoint | Servicio | Authority |
|---|---|---|
| `POST /api/v1/expedientes`, `PUT /{id}` | `ExpedienteService` (+ `ExpedienteValidator`) | `DEPOSITO_REGISTRAR` |
| `GET /api/v1/expedientes/{id}`, `/numero/{numero}` | `ExpedienteService` (`@Cacheable`) | `EXPEDIENTE_CONSULTAR` |
| `POST /api/v1/beneficiarios`, `GET /{id}`, `POST /buscar` | `BeneficiarioService` | `DEPOSITO_REGISTRAR` / `DEPOSITO_VALIDAR` |
| `PUT /api/v1/beneficiarios/{id}/vinculacion-usuario` (+ `/corregir`, `/desvincular`) | `BeneficiarioVinculacionService` → `identity-service` `GET /users/{id}/beneficiary-eligibility` | `BENEFICIARIO_VINCULAR_USUARIO` |
| `POST /api/v1/asociaciones`, `/{id}/desvincular` | `AsociacionService` | `DEPOSITO_REGISTRAR` |
| `POST /api/v1/asociaciones/{id}/solicitudes-revocacion` (+ `/subsanar`) | `AsociacionService` + `SolicitudCambioService` | `ASOCIACION_REVOCAR_SOLICITAR` |
| `GET /api/v1/asociaciones/{id}`, `/expediente/{id}`, `/historial` | `AsociacionService` | `ASOCIACION_CONSULTAR` |

La identidad del operador se toma **solo** de `Authentication.getName()` (claim `sub`), nunca del cuerpo de la petición.

## Reglas de negocio clave

- **Unicidad de asociación activa:** doble barrera, comprobación en el servicio + índice parcial `uq_beneficiario_expediente_activo` (`WHERE estado_asociacion = 'ACTIVO'`).
- **Cuatro ojos en revocación:** `V6` agrega el tipo `REVOCACION_ASOCIACION` y el `CHECK` `id_usuario_valida <> id_usuario_registra`; `V7` agrega subsanación y seguimiento de observadores.
- **Concurrencia:** bloqueo pesimista en la aprobación para que dos validadores no apliquen dos veces la misma decisión.
- **Privacidad:** el DNI no se escribe en logs ni en `auditoria_judicial`.

## Manejo de errores

`GlobalExceptionHandler` traduce: validación → `400`, sin permiso → `403`, inexistente → `404`, duplicado o conflicto de estado → `409`, autoaprobación → `409`/`422`. Respuesta `ProblemDetail` sin trazas.

## Estrategia de pruebas

- Dominio y unitarias: `ExpedienteDomainTest`, `BeneficiarioExpedienteDomainTest`, `ExpedienteServiceTest`, `BeneficiarioServiceTest`, `AsociacionServiceTest`, `BeneficiarioVinculacionServiceTest`, `TaskUx03ExpedienteYAsociacionTest`.
- Controlador y seguridad: `ExpedienteControllerTest`, `BeneficiarioVinculacionSecurityTest`, `JudicialControllersRbacSecurityTest`.
- Integración PostgreSQL 16 real: `FlywayV5ExpedienteRealIntegrationTest`, `BeneficiarioVinculacionPostgresIntegrationTest`, `AsociacionRevocacionCuatroOjosPostgresIntegrationTest`.
- Caché: `ExpedienteCacheTest`.
