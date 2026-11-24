package pe.gob.pj.ayacucho.reports.dto;

import java.time.Instant;

/**
 * Respuesta consolidada del último estado conocido del expediente en reports-service.
 */
public record ExpedienteResumenResponseDto(
        Long expedienteId,
        String numeroExpediente,
        String distritoJudicial,
        String tipoOrgano,
        String especialidad,
        String numeroJuzgado,
        String estadoActual,
        String materia,
        Instant fechaRegistro,
        Instant fechaUltimaActualizacion,
        Long ultimaVersion,
        Long totalVersiones,
        Long primeraVersion,
        boolean esHistorialCompleto,
        boolean tieneAnomalias
) {
}
