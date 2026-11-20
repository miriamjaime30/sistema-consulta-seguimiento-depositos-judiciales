package pe.gob.pj.ayacucho.reports.persistence.dlq;

import java.util.UUID;

/**
 * Registro de publicación pendiente a DLQ reclamado mediante fn_reclamar_dlq_outbox.
 */
public record DlqClaimRecord(
        long idDlq,
        String idempotencyKey,
        UUID eventId,
        String exchangeName,
        String routingKey,
        byte[] rawMessageBytes,
        UUID tokenLease
) {
}
