package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Detalle completo y seguro de un depósito judicial publicado para el beneficiario titular.
 * Todos los datos sustantivos se leen desde la {@link DepositoVersion} vigente acreditada,
 * omitiendo UUIDs internos de documentos, hashes, observaciones internas y datos de personal.
 */
public record MiDepositoDetalleResponse(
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
        Instant fechaUltimaVerificacion,
        String organoJurisdiccional,
        String secretario,
        String demandante,
        String demandado,
        String motivoDeposito
) {
    public static MiDepositoDetalleResponse from(
            DepositoVersion version,
            Instant fechaUltimaAprobacion,
            boolean verificado,
            Instant fechaUltimaVerificacion) {
        DepositoJudicial deposito = version.getDeposito();
        return new MiDepositoDetalleResponse(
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
                fechaUltimaVerificacion,
                version.getOrganoJurisdiccional(),
                version.getSecretario(),
                version.getDemandante(),
                version.getDemandado(),
                version.getMotivoDeposito()
        );
    }
}
