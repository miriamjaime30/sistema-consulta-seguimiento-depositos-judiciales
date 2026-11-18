package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;

import java.time.Instant;

/**
 * DTO de respuesta para una asociación beneficiario-expediente.
 */
public record AsociacionResponse(
    Long idRelacion,
    Long idBeneficiario,
    Long idExpediente,
    String relacionExpediente,
    Instant fechaInicio,
    Instant fechaFin,
    EstadoAsociacion estadoAsociacion,
    boolean autorizado,
    String motivoDesvinculacion,
    Instant creadoEn
) {
    public static AsociacionResponse from(BeneficiarioExpediente be) {
        return new AsociacionResponse(
            be.getIdRelacion(),
            be.getBeneficiario() != null ? be.getBeneficiario().getIdBeneficiario() : null,
            be.getExpediente() != null ? be.getExpediente().getIdExpediente() : null,
            be.getRelacionExpediente(),
            be.getFechaInicio(),
            be.getFechaFin(),
            be.getEstadoAsociacion(),
            be.isAutorizado(),
            be.getMotivoDesvinculacion(),
            be.getCreadoEn()
        );
    }
}
