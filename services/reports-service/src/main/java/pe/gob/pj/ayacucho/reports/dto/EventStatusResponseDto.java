package pe.gob.pj.ayacucho.reports.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Información operacional y de diagnóstico del estado de ingestión de un evento AMQP.
 */
public record EventStatusResponseDto(
        UUID eventId,
        String estadoInbox,
        String aggregateType,
        String aggregateId,
        Long aggregateVersion,
        Instant primerIntento,
        Instant ultimoIntento,
        Integer totalIntentos,
        boolean poseeAnomalia,
        String tipoAnomalia,
        String severidadAnomalia
) {
}
