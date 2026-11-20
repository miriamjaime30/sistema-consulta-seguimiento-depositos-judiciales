package pe.gob.pj.ayacucho.reports.persistence.dlq;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

/**
 * Repositorio JDBC para la tabla reports.inbox_dlq_outbox.
 * Gestiona la publicación terminal hacia DLQ cuando el mensaje ya fue confirmado con ACK en RabbitMQ.
 */
@Repository
public class DlqOutboxRepository {

    private final JdbcTemplate jdbcTemplate;

    public DlqOutboxRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Registra durablemente un evento terminal en la outbox de DLQ.
     */
    public long registrarDlqOutbox(
            String idempotencyKey,
            UUID eventId,
            long idRecepcion,
            String exchangeName,
            String routingKey,
            byte[] rawMessageBytes,
            String motivoError,
            int intentosFallidos
    ) {
        String sql = "SELECT reports.fn_registrar_dlq_outbox(?, ?, ?, ?, ?, ?, ?, ?)";
        Long idDlq = jdbcTemplate.queryForObject(
                sql,
                Long.class,
                idempotencyKey,
                eventId,
                idRecepcion,
                exchangeName,
                routingKey,
                rawMessageBytes,
                motivoError,
                intentosFallidos
        );
        return idDlq != null ? idDlq : 0L;
    }

    /**
     * Reclama atómicamente un lote de mensajes pendientes de publicación en DLQ con FOR UPDATE SKIP LOCKED.
     */
    public List<DlqClaimRecord> reclamarDlqOutbox(int batchSize, int leaseSeconds, String workerId) {
        String sql = "SELECT out_id_dlq, out_idempotency_key, out_event_id, " +
                "out_exchange_name, out_routing_key, out_raw_message_bytes, out_token_lease " +
                "FROM reports.fn_reclamar_dlq_outbox(?, ?, ?)";

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new DlqClaimRecord(
                        rs.getLong("out_id_dlq"),
                        rs.getString("out_idempotency_key"),
                        rs.getObject("out_event_id", UUID.class),
                        rs.getString("out_exchange_name"),
                        rs.getString("out_routing_key"),
                        rs.getBytes("out_raw_message_bytes"),
                        rs.getObject("out_token_lease", UUID.class)
                ),
                batchSize,
                leaseSeconds,
                workerId
        );
    }

    /**
     * Confirma la publicación exitosa en DLQ.
     */
    public boolean confirmarPublicacionDlq(long idDlq, UUID tokenLease) {
        String sql = "SELECT reports.fn_confirmar_publicacion_dlq(?, ?)";
        Boolean resultado = jdbcTemplate.queryForObject(sql, Boolean.class, idDlq, tokenLease);
        return Boolean.TRUE.equals(resultado);
    }

    /**
     * Asienta un fallo en el intento de publicación hacia DLQ, incrementando reintentos.
     */
    public boolean fallarPublicacionDlq(long idDlq, UUID tokenLease, String error) {
        String sql = "SELECT reports.fn_fallar_publicacion_dlq(?, ?, ?)";
        Boolean resultado = jdbcTemplate.queryForObject(sql, Boolean.class, idDlq, tokenLease, error);
        return Boolean.TRUE.equals(resultado);
    }
}
