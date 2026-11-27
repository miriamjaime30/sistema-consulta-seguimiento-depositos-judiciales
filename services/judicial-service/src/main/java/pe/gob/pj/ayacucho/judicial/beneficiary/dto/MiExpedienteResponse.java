package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;

import java.time.Instant;

/**
 * Proyección segura de un expediente judicial autorizado para consulta del beneficiario titular.
 * Omite campos internos de gestión procesal (motivo de desvinculación, IDs de personal o versión interna).
 */
public record MiExpedienteResponse(
        Long idExpediente,
        String numeroExpediente,
        Integer anio,
        String codigoDistritoJudicial,
        String tipoOrgano,
        String especialidad,
        String numeroJuzgado,
        String estado,
        String materia,
        String juez,
        String secretario,
        String relacionExpediente,
        Instant fechaAsociacion,
        Instant fechaInicio,
        Instant fechaFin
) {
    public static MiExpedienteResponse from(BeneficiarioExpediente asociacion) {
        Expediente exp = asociacion.getExpediente();
        return new MiExpedienteResponse(
                exp.getIdExpediente(),
                exp.getNumeroExpediente(),
                exp.getAnio(),
                exp.getCodigoDistritoJudicial(),
                exp.getTipoOrgano(),
                exp.getEspecialidad(),
                exp.getNumeroJuzgado(),
                exp.getEstado(),
                exp.getMateria(),
                exp.getJuez(),
                exp.getSecretario(),
                asociacion.getRelacionExpediente(),
                asociacion.getFechaAsociacion(),
                asociacion.getFechaInicio(),
                asociacion.getFechaFin()
        );
    }
}
