package pe.gob.pj.ayacucho.reports.dto;

import java.time.Instant;

/**
 * Representa una versión individual procesada dentro del timeline del expediente.
 * Excluye rigurosamente campos de transporte (bytes AMQP, hashes) y datos personales protegidos.
 */
public record ExpedienteVersionDto(
        Long version,
        String numeroExpediente,
        String distritoJudicial,
        String tipoOrgano,
        String especialidad,
        String numeroJuzgado,
        String estado,
        String materia,
        Instant fechaRegistro,
        Instant fechaActualizacion,
        String causalStatus
) {
}
