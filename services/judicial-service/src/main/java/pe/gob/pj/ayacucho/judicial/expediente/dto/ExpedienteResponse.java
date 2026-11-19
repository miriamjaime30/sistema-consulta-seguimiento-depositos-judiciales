package pe.gob.pj.ayacucho.judicial.expediente.dto;

import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;

import java.time.Instant;

/**
 * DTO de respuesta para un expediente judicial.
 */
public record ExpedienteResponse(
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
    Instant creadoEn,
    Instant actualizadoEn,
    Long versionAgregado
) {
    public ExpedienteResponse(
            Long idExpediente, String numeroExpediente, Integer anio, String codigoDistritoJudicial,
            String tipoOrgano, String especialidad, String numeroJuzgado, String estado,
            String materia, String juez, String secretario, Instant creadoEn, Instant actualizadoEn) {
        this(idExpediente, numeroExpediente, anio, codigoDistritoJudicial, tipoOrgano, especialidad,
             numeroJuzgado, estado, materia, juez, secretario, creadoEn, actualizadoEn, null);
    }

    public static ExpedienteResponse from(Expediente e) {
        return new ExpedienteResponse(
            e.getIdExpediente(),
            e.getNumeroExpediente(),
            e.getAnio(),
            e.getCodigoDistritoJudicial(),
            e.getTipoOrgano(),
            e.getEspecialidad(),
            e.getNumeroJuzgado(),
            e.getEstado(),
            e.getMateria(),
            e.getJuez(),
            e.getSecretario(),
            e.getCreadoEn(),
            e.getActualizadoEn(),
            e.getVersionAgregado()
        );
    }
}
