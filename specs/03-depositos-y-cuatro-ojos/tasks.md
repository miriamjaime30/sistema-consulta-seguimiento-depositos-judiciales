# Tareas — 03 Depósitos y validación de cuatro ojos

Leyenda: `[x]` implementado y verificado · `[ ]` pendiente.

- [x] 1. Tablas `deposito_judicial`, `deposito_version`, `solicitud_cambio`, `historial_deposito` con restricciones y triggers (`V1`)
  - _Requisitos: 3.3, 5.1, 2.2_ · Verifica: `PostgreSql16RealIntegrationTest`, `JpaEntityMappingTest`
- [x] 2. Registro de solicitudes con validación de payload por tipo
  - _Requisitos: 1.1–1.3_ · Verifica: `DepositoSolicitudPayloadValidatorTest`, `SolicitudCambioServiceTest`
- [x] 3. Unicidad del número de depósito, también entre solicitudes pendientes (`V9`)
  - _Requisitos: 1.2_ · Verifica: `SolicitudCambioUnicidadNumeroDepositoPostgresIntegrationTest`
- [x] 4. Retiro del alta directa: `POST /depositos/{id}/versiones` responde `410 Gone` (`TASK-77F`)
  - _Requisitos: 1.4_ · Verifica: `JudicialControllersRbacSecurityTest`
- [x] 5. Bandeja de pendientes paginada y filtrable, con índice parcial (`V8`)
  - _Requisitos: 2.1_ · Verifica: `SolicitudCambioPendientesPostgresIntegrationTest`, `SolicitudCambioPaginacionServiceTest`, `FlywayV8PartialIndexPostgresIntegrationTest`
- [x] 6. Aprobación con cuatro ojos en servicio y BD; alta atómica del depósito al aprobar
  - _Requisitos: 2.2, 2.3, 2.6_ · Verifica: `SolicitudCambioAltaDepositoAprobacionPostgresIntegrationTest`, `SolicitudCambioServiceTest` (`aprobar_validadorDiferente_apruebaExitosamente`)
- [x] 7. Observación, subsanación y rechazo (`V7`)
  - _Requisitos: 2.4, 2.5_ · Verifica: `SolicitudCambioDepositoValidacionPostgresIntegrationTest`
- [x] 8. Modificación con nueva versión inmutable y bloqueo de campos financieros
  - _Requisitos: 3.1, 3.2, 3.4_ · Verifica: `SolicitudCambioModificacionDepositoAprobacionPostgresIntegrationTest`, `DepositoVersionesHistorialPostgresIntegrationTest`
- [x] 9. Restricción de enlace de `ALTA_DEPOSITO` aprobada ↔ depósito (`V10`)
  - _Requisitos: 4.2_ · Verifica: `FlywayV10AltaDepositoConstraintPostgresIntegrationTest`
- [x] 10. Bandeja "Cuatro Ojos" y formularios en el frontend
  - _Requisitos: 2.1–2.5_ · Verifica: `SolicitudesValidacionPanel.test.tsx`, E2E `04-validador.spec.ts`
- [ ] 11. Aplicar la transición a `ANULADO` al aprobar una `ANULACION_DEPOSITO` (RF-26 parcial)
  - _Requisitos: 5.2_
- [ ] 12. Exponer el campo `observacion` del depósito en el registro (RF-18 parcial)
- [ ] 13. Listado de depósitos por expediente para el personal (RF-14 parcial)
- [x] 14. Datos de demostración en Azure: 8 solicitudes `ALTA_DEPOSITO` (6 aprobadas, 1 pendiente, 1 observada)
