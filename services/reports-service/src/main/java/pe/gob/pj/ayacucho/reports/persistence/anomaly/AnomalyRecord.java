package pe.gob.pj.ayacucho.reports.persistence.anomaly;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Representación inmutable de una anomalía registrada en reports.anomalia_evento.
 */
public record AnomalyRecord(
        long idAnomalia,
        String idempotencyKey,
        boolean esNuevo,
        int intentosObservados
) {}
