package pe.gob.pj.ayacucho.reports.dto;

import java.util.List;

/**
 * Respuesta completa para el endpoint de timeline del expediente.
 * Proporciona el historial ordenado cronológicamente por versión y metadatos de integridad causal.
 */
public record ExpedienteTimelineResponseDto(
        Long expedienteId,
        String numeroExpediente,
        Long totalVersionesRegistradas,
        Long primeraVersionRegistrada,
        Long ultimaVersionRegistrada,
        boolean historialCompleto,
        List<Long> versionesFaltantes,
        boolean versionesFaltantesTruncadas,
        Long totalVersionesFaltantes,
        List<ExpedienteVersionDto> versiones
) {
}
