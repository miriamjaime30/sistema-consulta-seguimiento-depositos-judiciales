package pe.gob.pj.ayacucho.reports.persistence.inbox;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Registro de evento reclamado atómicamente por el recuperador del inbox mediante fn_reclamar_inbox_pendientes.
 */
public record InboxClaimRecord(
        UUID eventId,
        long idRecepcion,
        byte[] rawMessageBytes,
        String canonicalHash,
        UUID leaseToken,
        long fenceVersion,
        int intentos,
        OffsetDateTime proximoIntentoEn
) {
}
