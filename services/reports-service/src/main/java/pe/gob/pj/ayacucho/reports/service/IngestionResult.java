package pe.gob.pj.ayacucho.reports.service;

import java.util.UUID;

/**
 * Resultado integral del procesamiento y deduplicación de un evento judicial.
 */
public record IngestionResult(
        UUID eventId,
        String status,                  // 'PROCESADO', 'DUPLICADO_IGNORADO', 'ANOMALIA_REGISTRADA', 'CONFLICTO_BLOQUEO'
        String detalle,
        Long idRecepcion,
        Long idCandidato,
        Long idAnomalia
) {
    public static IngestionResult procesado(UUID eventId, long idRecepcion, long idCandidato) {
        return new IngestionResult(eventId, "PROCESADO", "Evento procesado y confirmado", idRecepcion, idCandidato, null);
    }

    public static IngestionResult duplicado(UUID eventId, long idRecepcion) {
        return new IngestionResult(eventId, "DUPLICADO_IGNORADO", "Duplicado exacto reconocido, sin efectos secundarios", idRecepcion, null, null);
    }

    public static IngestionResult anomalia(UUID eventId, long idRecepcion, long idAnomalia, String detalle) {
        return new IngestionResult(eventId, "ANOMALIA_REGISTRADA", detalle, idRecepcion, null, idAnomalia);
    }

    public static IngestionResult conflicto(UUID eventId, long idRecepcion, String detalle) {
        return new IngestionResult(eventId, "CONFLICTO_BLOQUEO", detalle, idRecepcion, null, null);
    }
}
