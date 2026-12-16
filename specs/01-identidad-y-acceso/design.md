# Diseño — 01 Identidad y acceso

## Visión general

La identidad se centraliza en `identity-service`, que emite JWT RS256. El `api-gateway` (Spring Cloud Gateway) es el único punto de entrada: valida el JWT contra el JWKS, limpia cabeceras suplantables y enruta. Cada servicio vuelve a validar el token (defensa en profundidad) y autoriza con `@PreAuthorize`.

```mermaid
sequenceDiagram
    actor U as Usuario
    participant F as Frontend (React)
    participant C as Caddy (HTTPS)
    participant G as api-gateway
    participant I as identity-service
    participant R as Redis
    participant DB as identity_db
    U->>F: usuario + contraseña
    F->>C: POST /api/v1/auth/login
    C->>G: (rate limit 10/min/IP)
    G->>I: login
    I->>R: ¿cuenta bloqueada? / contador de intentos
    I->>DB: usuario + hash Argon2id
    I-->>F: access JWT RS256 (15 min) + refresh (7 d)
    F->>G: GET /api/v1/... Authorization: Bearer
    G->>I: JWKS (cacheado)
    G->>G: valida firma, limpia X-User*/X-Roles
    G->>Servicio: petición + X-Correlation-Id
```

## Componentes e interfaces

| Componente | Responsabilidad | Clases principales |
|---|---|---|
| `AuthController` | login, refresh, logout | `TokenServiceImpl`, `BruteForceProtectionServiceImpl` |
| `JwksController` | publica la clave pública | `RsaKeyProvider` |
| `PasswordRecoveryController` | recuperación y cambio de contraseña | `PasswordRecoveryRateLimitServiceImpl` |
| `UserController`, `RoleController` | cuentas, roles, catálogo de permisos | `UserService` |
| `AuditController` | consulta de auditoría IAM | `AuditoriaIdentityService` |
| `api-gateway` `SecurityConfig` | validación JWT reactiva, rutas públicas | `UntrustedIdentityHeadersGlobalFilter`, filtro de correlación |
| Frontend | sesión y guardas de ruta | `AuthContext`, `ProtectedRoute.tsx` |

Contratos REST completos: [`docs/architecture/02-contratos-servicios-y-eventos.md` §2.1](../../docs/architecture/02-contratos-servicios-y-eventos.md).

## Modelo de datos (`identity_db`)

- `usuario` (UUID, username/correo únicos sin distinguir mayúsculas, hash Argon2id, estado).
- `rol`, `permiso`, `usuario_rol`, `rol_permiso` (sembrados por Flyway `V2`, `V4`, `V5`, `V6`, `V9`).
- `refresh_token` (familia, rotación, revocación), `password_reset_token` (`V7`).
- `auditoria_identity` (append-only; `V7`/`V8` impiden `UPDATE`/`DELETE`/`TRUNCATE`).

## Decisiones

| Decisión | Motivo |
|---|---|
| RS256 + JWKS en vez de HS256 | Los servicios validan sin compartir un secreto; la clave privada solo vive en `identity-service`. |
| Access token corto (15 min) + refresh rotativo | Limita el daño de un token robado y detecta reutilización. |
| Contadores en Redis | El bloqueo funciona igual con varias réplicas. |
| Secretos por archivo (`/run/secrets`, configtree) | No hay contraseñas en variables de entorno ni en Git. |
| Validación doble (gateway + servicio) | Si alguien llega al servicio sin pasar por el gateway, igual es rechazado. |

## Manejo de errores

`401` sin token o token inválido; `403` rol insuficiente; `409` duplicado; `423`/`429` bloqueo o límite. Respuestas JSON sin trazas internas.

## Estrategia de pruebas

- Unitarias: `TokenServiceTest`, `BruteForceProtectionServiceTest`, `PasswordEncoderConfigTest`, `AuthControllerTest`, `UserControllerTest`.
- Integración (Testcontainers PostgreSQL + Redis): `BruteForceProtectionRedisIntegrationTest`, `AuthenticationAuditPostgresRedisIntegrationTest`, `AuditQueryPostgresIntegrationTest`, `FlywayV6V7IamClosurePostgresIntegrationTest`.
- Extremo a extremo de servicios: `IdentityGatewayJudicialAuthenticationE2eTest`.
- Navegador real (Playwright): `e2e/tests/01-publico.spec.ts` y el inicio de sesión de cada rol.
