# Tareas — 02 Expedientes, beneficiarios y asociaciones

Leyenda: `[x]` implementado y verificado · `[ ]` pendiente.

- [x] 1. Esquema `judicial_db` inicial (`V1`): `expediente`, `beneficiario`, `beneficiario_expediente`, `auditoria_judicial` con trigger de inmutabilidad
  - _Requisitos: 4.2, 6.2_ · Verifica: `PostgreSql16RealIntegrationTest`
- [x] 2. Registro de expedientes con `ExpedienteValidator` (formato y coherencia del número)
  - _Requisitos: 1.1–1.3_ · Verifica: `ExpedienteDomainTest`, `ExpedienteServiceTest`, `ExpedienteControllerTest` (`registrar_retorna201Created`)
- [x] 3. Actualización con versionado del agregado (`V5`) y evento Outbox
  - _Requisitos: 1.4_ · Verifica: `FlywayV5ExpedienteRealIntegrationTest`, `ExpedienteOutboxV2RealIntegrationTest`
- [x] 4. Caché Cache-Aside de consultas de expediente (Redis) con invalidación al actualizar
  - _Requisitos: 1.5_ · Verifica: `ExpedienteCacheTest` (detalle en spec 06, tarea 5)
- [x] 5. Registro de beneficiarios con DNI de 8 dígitos y sin DNI en logs
  - _Requisitos: 2.1–2.3_ · Verifica: `BeneficiarioServiceTest`
- [ ] 6. Actualización de datos personales del beneficiario con auditoría (RF-07)
  - _Requisitos: 2.4_
- [x] 7. Vinculación beneficiario ↔ cuenta de usuario, con verificación de elegibilidad en `identity-service`, corrección y desvinculación
  - _Requisitos: 3.1–3.3_ · Verifica: `BeneficiarioVinculacionServiceTest`, `BeneficiarioVinculacionPostgresIntegrationTest`, `BeneficiarioVinculacionSecurityTest`
- [x] 8. Asociación beneficiario–expediente con unicidad de asociación activa y desvinculación
  - _Requisitos: 4.1–4.3_ · Verifica: `AsociacionServiceTest`, `BeneficiarioExpedienteDomainTest`
- [x] 9. Revocación con cuatro ojos (`V6`, `V7`): solicitud, observación, subsanación, aprobación concurrente idempotente
  - _Requisitos: 5.1–5.5_ · Verifica: `AsociacionRevocacionCuatroOjosPostgresIntegrationTest` (`dosValidadoresConcurrentesSoloUnoApruebaYReintentoEsIdempotente`)
- [x] 10. Auditoría de cada operación con el `sub` del JWT como autor
  - _Requisitos: 6.1_ · Verifica: `JudicialIdentityAttributionIntegrationTest`
- [x] 11. Pantallas del área judicial para expedientes y asociaciones (React)
  - _Requisitos: 1.1, 4.1_ · Verifica: pruebas `TaskUx03*` del frontend; E2E `03-personal-judicial.spec.ts`
- [x] 12. Datos de demostración en el entorno de Azure (4 expedientes, 3 beneficiarios, 4 asociaciones) cargados por la API
