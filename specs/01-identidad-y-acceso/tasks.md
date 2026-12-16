# Tareas — 01 Identidad y acceso

Leyenda: `[x]` implementado y verificado · `[ ]` pendiente.

- [x] 1. Esquema `identity_db` y semillas de roles/permisos con Flyway (`V1`–`V9`)
  - Índices únicos sin distinguir mayúsculas (`V3`); permisos de asociación y beneficiario (`V5`, `V6`, `V9`).
  - _Requisitos: 4.2, 5.3_ · Verifica: `FlywaySchemaMigrationIntegrationTest`, `FlywaySeedRolesAndPermissionsStructureTest`
- [x] 2. Hash de contraseñas con Argon2id
  - _Requisitos: 1.6_ · Verifica: `PasswordEncoderConfigTest`
- [x] 3. Emisión de JWT RS256 y publicación del JWKS
  - 3.1 `RsaKeyProvider` lee la clave desde archivo secreto (configtree). Verifica: `RsaKeyProviderTest`, `JwtRsaConfigTreeSecretsTest`
  - 3.2 `JwksController`. Verifica: `JwksControllerTest`
  - _Requisitos: 1.1, 5.1_
- [x] 4. Login, refresh rotativo con detección de reutilización y logout
  - _Requisitos: 1.1–1.5_ · Verifica: `AuthControllerTest`, `TokenServiceTest`
- [x] 5. Bloqueo por fuerza bruta en Redis (5 intentos, 30 min)
  - _Requisitos: 2.1, 2.2_ · Verifica: `BruteForceProtectionServiceTest`, `BruteForceProtectionRedisIntegrationTest`
- [x] 6. Recuperación de contraseña con token de 15 min y límites por IP/correo
  - _Requisitos: 3.1–3.3_ · Verifica: `PasswordRecoveryControllerTest`, `PasswordRecoveryServiceTest`, `PasswordRecoveryPostgresRedisIntegrationTest`
- [x] 7. Gestión de usuarios y asignación de roles
  - _Requisitos: 4.1–4.4_ · Verifica: `UserControllerTest` (`duplicateUserReturns409`, `adminAssignsRoles`), `UserServiceTest`
- [ ] 7.1 Gestión administrativa de permisos por rol (hoy `rol_permiso` se fija por migración; RF-03 parcial)
- [x] 8. Gateway: validación JWT, limpieza de cabeceras y correlación
  - _Requisitos: 5.1, 5.2_ · Verifica: `GatewayHeaderAndCorrelationIntegrationTest`
- [x] 9. `@PreAuthorize` en todos los controladores y Actuator restringido
  - _Requisitos: 5.3, 5.5_ · Verifica: `JudicialControllersRbacSecurityTest`, `ActuatorSecurityIntegrationTest`
- [x] 10. Guardas de ruta y menús por rol en el frontend
  - _Requisitos: 5.4_ · Verifica: `ProtectedRoute.test.tsx`; E2E `03-personal-judicial.spec.ts`, `04-validador.spec.ts`
- [x] 11. Auditoría IAM inmutable y su consulta
  - _Requisitos: 6.1–6.3_ · Verifica: `AuthenticationAuditPostgresRedisIntegrationTest`, `AuditQueryPostgresIntegrationTest`, `AuditControllerTest`
- [x] 12. Límite de 10 logins/min/IP en el proxy de borde (Caddy) del despliegue público
  - _Requisitos: 2.3_ · Implementado en `deploy/demo/` (Caddyfile); verificado manualmente contra el sitio (respuesta `429`).
- [ ] 13. Consulta vía API de la auditoría judicial (hoy solo la IAM es consultable; RF-40 parcial)
