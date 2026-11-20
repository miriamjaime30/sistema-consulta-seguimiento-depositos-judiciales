package pe.gob.pj.ayacucho.reports.persistence.inbox;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Registro de recepción huérfana (guardada en inbox_recepcion_amqp sin fila en deduplicación).
 */
public record OrphanReceptionRecord(
        long idRecepcion,
        OffsetDateTime receivedAt,
        UUID eventIdDeclarado,
        byte[] rawMessageBytes,
        String rawPayloadSha256,
        String canonicalHash
) {
}
