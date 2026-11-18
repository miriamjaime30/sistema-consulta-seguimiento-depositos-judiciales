package pe.gob.pj.ayacucho.judicial.deposit.dto;

import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * DTO de respuesta para un depósito judicial.
 */
public record DepositoResponse(
    Long idDeposito,
    Long idExpediente,
    Long idBeneficiario,
    String numeroDeposito,
    String depositante,
    String moneda,
    BigDecimal monto,
    EstadoDeposito estadoDeposito,
    Instant fechaEmision,
    Long versionControl,
    Instant creadoEn,
    Instant actualizadoEn
) {
    public static DepositoResponse from(DepositoJudicial d) {
        return new DepositoResponse(
            d.getIdDeposito(),
            d.getExpediente() != null ? d.getExpediente().getIdExpediente() : null,
            d.getBeneficiario() != null ? d.getBeneficiario().getIdBeneficiario() : null,
            d.getNumeroDeposito(),
            d.getDepositante(),
            d.getMoneda(),
            d.getMonto(),
            d.getEstadoDeposito(),
            d.getFechaEmision(),
            d.getVersionControl(),
            d.getCreadoEn(),
            d.getActualizadoEn()
        );
    }
}
