package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Resumen seguro de un depósito judicial publicado para su beneficiario titular.
 * Los datos monetarios y de identificación provienen exclusivamente de la versión vigente acreditada
 * y diferencia estrictamente las fechas de emisión, registro, aprobación y verificación.
 */
public record MiDepositoResumenResponse(
        Long idDeposito,
        Long idExpediente,
        String numeroExpediente,
        String numeroDeposito,
        String depositante,
        String moneda,
        BigDecimal monto,
        EstadoDeposito estadoDeposito,
        Instant fechaEmision,
        Instant fechaRegistro,
        Long idVersionVigente,
        Instant fechaPublicacionVersion,
        Instant fechaUltimaAprobacion,
        boolean verificado,
        Instant fechaUltimaVerificacion
) {
    public static MiDepositoResumenResponse from(
            DepositoVersion version,
            Instant fechaUltimaAprobacion,
            boolean verificado,
            Instant fechaUltimaVerificacion) {
        DepositoJudicial deposito = version.getDeposito();
        return new MiDepositoResumenResponse(
                deposito.getIdDeposito(),
                deposito.getExpediente().getIdExpediente(),
                deposito.getExpediente().getNumeroExpediente(),
                version.getNumeroDeposito(),
                version.getDepositante(),
                version.getMoneda(),
                version.getMonto(),
                deposito.getEstadoDeposito(),
                deposito.getFechaEmision(),
                deposito.getCreadoEn(),
                version.getIdVersion(),
                version.getCreadoEn(),
                fechaUltimaAprobacion,
                verificado,
                fechaUltimaVerificacion
        );
    }
}
