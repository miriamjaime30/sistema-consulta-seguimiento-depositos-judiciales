package pe.gob.pj.ayacucho.judicial.report.dto;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Representa un depósito judicial autorizado y publicado para el beneficiario,
 * con los datos inmutables del Banco de la Nación y datos procesales de la versión vigente.
 */
public record ReporteDepositoItem(
        Long idDeposito,
        String numeroDeposito,
        BigDecimal monto,
        String moneda,
        String depositante,
        Instant fechaEmision,
        String numeroExpediente,
        String organoJurisdiccional,
        String secretario,
        Long idVersion,
        String estado
) {
}
