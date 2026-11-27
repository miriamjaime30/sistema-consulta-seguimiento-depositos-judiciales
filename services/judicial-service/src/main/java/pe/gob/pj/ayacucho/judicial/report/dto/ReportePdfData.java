package pe.gob.pj.ayacucho.judicial.report.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Immutable data transfer object for an informational judicial-deposit PDF. */
public record ReportePdfData(
        String beneficiarioNombreCompleto,
        String beneficiarioTipoDocumento,
        String beneficiarioNumeroDocumento,
        String ambitoConsulta,
        Long idExpedienteFiltro,
        Instant fechaEmision,
        List<ReporteDepositoItem> items,
        Map<String, BigDecimal> totalesPorMoneda
) {
    /** Kept as a convenience API; canonicalization is centralized in ReportePdfManifest. */
    public String calcularHashManifiestoDatos() {
        return ReportePdfManifest.from(this).sha256();
    }
}
