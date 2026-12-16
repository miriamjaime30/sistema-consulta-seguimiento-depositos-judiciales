# Tareas — 04 Portal del beneficiario y reportes PDF

Leyenda: `[x]` implementado y verificado · `[ ]` pendiente.

- [x] 1. Endpoints `/mis-expedientes` con aislamiento por `sub`
  - _Requisitos: 1.1–1.3_ · Verifica: `MisConsultasBeneficiarioPostgresIntegrationTest` (`aislamientoEntreBeneficiarios_…`), `MisConsultasBeneficiarioSecurityTest`
- [x] 2. Endpoints `/mis-depositos` solo con versiones acreditadas, filtros y paginación
  - _Requisitos: 2.1, 2.2_ · Verifica: `PortalBeneficiarioConsultaServiceTest`, `MisConsultasBeneficiarioPostgresIntegrationTest` (`…exclusionNullYNoValidados`)
- [x] 3. Historial de estados del depósito en el portal
  - _Requisitos: 2.3_ · Verifica: `MisConsultasBeneficiarioPostgresIntegrationTest`
- [ ] 4. Búsqueda por número de expediente en el portal (RF-20 parcial)
  - _Requisitos: 2.4_
- [x] 5. Generador PDF con marca de agua en todas las páginas, sin PDF parcial ante errores
  - _Requisitos: 3.1–3.3_ · Verifica: `PdfReportGeneratorTest` (`generarPdf_multipaginaMarcaDeAguaEnTodasLasPaginas`, `generarPdf_errorMarcaAgua_noDevuelvePdfParcial`)
- [x] 6. Cabecera `X-Report-SHA256` y auditoría inmutable de descargas (`V11`–`V13`)
  - _Requisitos: 3.4_ · Verifica: `MisDepositosReporteSecurityTest`, `AuditoriaReporteV12PostgresIntegrationTest`, `AuditoriaReporteV13RoleMembershipPostgresIntegrationTest`
- [ ] 7. Incluir el historial de estados en el PDF (RF-30 parcial)
  - _Requisitos: 3.5_
- [x] 8. Pantallas del portal en React con estados de carga/vacío/error
  - _Requisitos: 4.3_ · Verifica: `PortalExpedientes.test.tsx`, `PortalDepositos.test.tsx`, `PortalBeneficiarioUX.test.tsx`
- [x] 9. Diseño adaptable (media queries)
  - _Requisitos: 4.1_ · Verifica: `HeaderLogoResponsive.test.tsx` (solo cabecera)
- [x] 10. Pruebas E2E en navegador real del portal contra el despliegue de Azure
  - _Requisitos: 4.2_ · Verifica: `e2e/tests/02-beneficiario.spec.ts` (Playwright, Chromium)
- [ ] 11. Solicitud y gestión de constancias oficiales (RF-32..RF-34)
  - _Requisitos: 5.1_
- [ ] 12. `notifications-service` y notificaciones al beneficiario y al personal (RF-35..RF-37)
  - _Requisitos: 5.2_
