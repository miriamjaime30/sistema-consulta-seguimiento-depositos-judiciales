package pe.gob.pj.ayacucho.judicial.deposit.dto;

import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * DTO de respuesta para una versión de depósito.
 */
public record DepositoVersionResponse(
    Long idVersion,
    Long idDeposito,
    String numeroDeposito,
    String depositante,
    String moneda,
    BigDecimal monto,
    String organoJurisdiccional,
    String secretario,
    String demandante,
    String demandado,
    String motivoDeposito,
    UUID proveidoArchivoUuid,
    boolean esVigente,
    Instant creadoEn
) {
    public static DepositoVersionResponse from(DepositoVersion v) {
        return new DepositoVersionResponse(
            v.getIdVersion(),
            v.getDeposito() != null ? v.getDeposito().getIdDeposito() : null,
            v.getNumeroDeposito(),
            v.getDepositante(),
            v.getMoneda(),
            v.getMonto(),
            v.getOrganoJurisdiccional(),
            v.getSecretario(),
            v.getDemandante(),
            v.getDemandado(),
            v.getMotivoDeposito(),
            v.getProveidoArchivoUuid(),
            v.isEsVigente(),
            v.getCreadoEn()
        );
    }
}
