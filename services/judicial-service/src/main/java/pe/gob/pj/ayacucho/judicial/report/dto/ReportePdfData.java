package pe.gob.pj.ayacucho.judicial.report.dto;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Manifiesto de datos consolidado para la generación del reporte PDF informativo.
 */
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
    /**
     * Calcula el hash criptográfico SHA-256 sobre el manifiesto canónico de datos del reporte.
     * Este hash representa la integridad del contenido estructurado impreso en el documento.
     */
    public String calcularHashManifiestoDatos() {
        StringBuilder sb = new StringBuilder();
        sb.append("BENEFICIARIO:").append(beneficiarioTipoDocumento).append(":").append(beneficiarioNumeroDocumento).append("|");
        sb.append("AMBITO:").append(ambitoConsulta).append("|");
        sb.append("FECHA:").append(fechaEmision.toEpochMilli()).append("|");
        sb.append("ITEMS_COUNT:").append(items != null ? items.size() : 0).append("|");
        if (items != null) {
            for (ReporteDepositoItem item : items) {
                sb.append("[")
                  .append(item.idDeposito()).append(";")
                  .append(item.numeroDeposito()).append(";")
                  .append(item.moneda()).append(";")
                  .append(item.monto()).append(";")
                  .append(item.numeroExpediente())
                  .append("]");
            }
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashBytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo SHA-256 no disponible en la plataforma JVM", e);
        }
    }
}
