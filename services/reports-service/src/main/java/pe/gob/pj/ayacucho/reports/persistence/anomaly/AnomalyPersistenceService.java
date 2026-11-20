package pe.gob.pj.ayacucho.reports.persistence.anomaly;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Servicio de persistencia durable de anomalías de eventos.
 * <p>
 * Regla innegociable TASK-JUD-06-E-02-IMPLEMENT-02:
 * La persistencia de anomalías se ejecuta en una frontera transaccional independiente
 * {@code Propagation.REQUIRES_NEW} para sobrevivir a cualquier rollback de la operación principal.
 */
@Service
public class AnomalyPersistenceService {

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate requiresNewTemplate;

    public AnomalyPersistenceService(JdbcTemplate jdbcTemplate) {
        this(jdbcTemplate, null);
    }

    @Autowired
    public AnomalyPersistenceService(JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
        this.jdbcTemplate = jdbcTemplate;
        if (transactionManager != null) {
            this.requiresNewTemplate = new TransactionTemplate(transactionManager);
            this.requiresNewTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        } else {
            this.requiresNewTemplate = null;
        }
    }

    /**
     * Persiste durablemente una anomalía en una transacción independiente (REQUIRES_NEW).
     * Si la transacción principal hace rollback, la evidencia de esta anomalía permanece intacta en PostgreSQL.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AnomalyRecord registrarAnomaliaDurable(
            String idempotencyKey,
            Long idRecepcion,
            OffsetDateTime receivedAt,
            UUID eventId,
            UUID correlationId,
            String aggregateType,
            String aggregateId,
            Long expectedVersion,
            Long receivedVersion,
            String tipoAnomalia,
            String severidad,
            String alcanceAnomalia,
            byte[] rawMessageBytes,
            String descripcionError,
            UUID operadorId
    ) {
        if (requiresNewTemplate != null) {
            return requiresNewTemplate.execute(status -> doRegistrarAnomalia(
                    idempotencyKey, idRecepcion, receivedAt, eventId, correlationId,
                    aggregateType, aggregateId, expectedVersion, receivedVersion,
                    tipoAnomalia, severidad, alcanceAnomalia, rawMessageBytes, descripcionError, operadorId
            ));
        } else {
            return doRegistrarAnomalia(
                    idempotencyKey, idRecepcion, receivedAt, eventId, correlationId,
                    aggregateType, aggregateId, expectedVersion, receivedVersion,
                    tipoAnomalia, severidad, alcanceAnomalia, rawMessageBytes, descripcionError, operadorId
            );
        }
    }

    private AnomalyRecord doRegistrarAnomalia(
            String idempotencyKey,
            Long idRecepcion,
            OffsetDateTime receivedAt,
            UUID eventId,
            UUID correlationId,
            String aggregateType,
            String aggregateId,
            Long expectedVersion,
            Long receivedVersion,
            String tipoAnomalia,
            String severidad,
            String alcanceAnomalia,
            byte[] rawMessageBytes,
            String descripcionError,
            UUID operadorId
    ) {
        String sql = "SELECT out_id_anomalia, out_es_nuevo, out_intentos " +
                "FROM reports.fn_registrar_anomalia(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        return jdbcTemplate.queryForObject(
                sql,
                (rs, rowNum) -> new AnomalyRecord(
                        rs.getLong("out_id_anomalia"),
                        idempotencyKey,
                        rs.getBoolean("out_es_nuevo"),
                        rs.getInt("out_intentos")
                ),
                idempotencyKey,
                idRecepcion,
                receivedAt,
                eventId,
                correlationId,
                aggregateType,
                aggregateId,
                expectedVersion,
                receivedVersion,
                tipoAnomalia,
                severidad,
                alcanceAnomalia,
                rawMessageBytes,
                descripcionError,
                operadorId
        );
    }
}
