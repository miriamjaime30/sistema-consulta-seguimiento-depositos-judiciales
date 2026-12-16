# Diseño — 04 Portal del beneficiario y reportes PDF

## Visión general

El portal es parte de la SPA React (`frontend/src/pages/portal/*`). Los datos salen de `judicial-service` (`MisConsultasBeneficiarioController`, `MisDepositosReporteController`) a través del gateway. La titularidad se resuelve en el servidor con el `sub` del JWT.

```mermaid
sequenceDiagram
    actor B as Beneficiario
    participant P as Portal (React)
    participant G as api-gateway
    participant J as judicial-service
    participant DB as judicial_db
    B->>P: Mis depósitos
    P->>G: GET /api/v1/mis-depositos (Bearer)
    G->>J: JWT validado (sub = UUID)
    J->>DB: beneficiario WHERE id_usuario = sub
    J->>DB: depósitos de asociaciones ACTIVO + versión acreditada por solicitud APROBADA
    J-->>P: PageResponse<MiDepositoResponse>
    B->>P: Descargar PDF
    P->>G: GET /api/v1/mis-depositos/reporte-pdf
    J->>J: PdfReportGenerator + marca de agua + SHA-256
    J->>DB: INSERT auditoria_reporte_descarga
    J-->>P: application/pdf + X-Report-SHA256
```

## Componentes

| Capa | Elemento | Responsabilidad |
|---|---|---|
| Frontend | `BeneficiaryHomePage`, `MisExpedientesPage`, `MiExpedienteDetailPage`, `MisDepositosPage`, `MiDepositoDetailPage`, `BeneficiaryProfilePage` | Pantallas del portal |
| Frontend | `portalBeneficiario.service.ts` | Cliente HTTP tipado |
| Backend | `MisConsultasBeneficiarioController` → `PortalBeneficiarioConsultaService` | Consultas con aislamiento por titular |
| Backend | `MisDepositosReporteController` → `DepositoReporteService` → `PdfReportGenerator` | PDF informativo (ADR-015) |
| BD | `auditoria_reporte_descarga` (`V11`–`V13`) | Registro inmutable de descargas |

Authorities: `hasRole('BENEFICIARIO')` + `BENEFICIARIO_EXPEDIENTE_CONSULTAR` / `BENEFICIARIO_DEPOSITO_CONSULTAR` / `REPORTE_PROPIO_CONSULTAR`.

## Decisiones

- **`404` en vez de `403` para recursos ajenos:** no se revela la existencia de expedientes de terceros.
- **PDF generado en `judicial-service` (ADR-015):** los datos acreditados ya están ahí; evita copiar datos sensibles a otro servicio.
- **Hash SHA-256 ≠ firma digital:** solo verifica integridad; el reporte lo dice explícitamente.
- **Caché HTTP:** `index.html` con `no-cache` y recursos `/assets/*` con `immutable` (spec 06), para que el portal cargue rápido sin servir versiones viejas.

## Estrategia de pruebas

- Backend: `PortalBeneficiarioConsultaServiceTest`, `MisConsultasBeneficiarioPostgresIntegrationTest` (aislamiento entre beneficiarios, exclusión de no validados, paginación), `MisConsultasBeneficiarioSecurityTest`, `MisConsultasBeneficiarioGatewayE2eIntegrationTest`, `PdfReportGeneratorTest`, `MisDepositosReporteSecurityTest`, `AuditoriaReporteV12PostgresIntegrationTest`.
- Frontend (Vitest + JSDOM): `PortalExpedientes.test.tsx`, `PortalDepositos.test.tsx`, `PortalBeneficiarioUX.test.tsx`, `PortalRoutingAndNav.test.tsx`, `MiDepositoDetailPdfCancelacion.test.tsx`, `HeaderLogoResponsive.test.tsx`.
- Navegador real (Playwright, contra Azure): `e2e/tests/02-beneficiario.spec.ts`.
