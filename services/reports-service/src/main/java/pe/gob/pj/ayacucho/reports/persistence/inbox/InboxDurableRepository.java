package pe.gob.pj.ayacucho.reports.persistence.inbox;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Repositorio de persistencia y recuperación durable del Inbox (Migración V6).
 * Encapsula las funciones SECURITY DEFINER de PostgreSQL.
 */
@Repository
public class InboxDurableRepository {

    private final JdbcTemplate jdbcTemplate;

    public InboxDurableRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Registra una trama binaria en inbox_recepcion_amqp con metadatos de transporte V6.
     */
    public long registrarRecepcionV6(
            OffsetDateTime receivedAt,
            UUID eventIdDeclarado,
            byte[] rawMessageBytes,
            String rawPayloadSha256,
            String jsonEnvelope,
            byte[] canonicalBytes,
            String canonicalHash,
            boolean esValidoEcstV2,
            String routingKey,
            String messageId
    ) {
        String sql = "SELECT reports.fn_registrar_recepcion_v6(?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?)";
        Long idRecepcion = jdbcTemplate.queryForObject(
                sql,
                Long.class,
                receivedAt,
                eventIdDeclarado,
                rawMessageBytes,
                rawPayloadSha256,
                jsonEnvelope,
                canonicalBytes,
                canonicalHash,
                esValidoEcstV2,
                routingKey,
                messageId
        );
        return idRecepcion != null ? idRecepcion : 0L;
    }

    /**
     * Actualiza el estado de una recepción en inbox_recepcion_amqp.
     */
    public boolean actualizarEstadoRecepcion(long idRecepcion, String nuevoEstado) {
        String sql = "SELECT reports.fn_actualizar_estado_recepcion(?, ?)";
        Boolean resultado = jdbcTemplate.queryForObject(sql, Boolean.class, idRecepcion, nuevoEstado);
        return Boolean.TRUE.equals(resultado);
    }

    /**
     * Registra un fallo transitorio y programa el próximo reintento con Full Jitter.
     */
    public TransientFailureResult registrarFalloTransitorio(
            UUID eventId,
            UUID leaseToken,
            long fenceVersion,
            OffsetDateTime proximoIntento,
            String motivoError
    ) {
        String sql = "SELECT out_resultado, out_intentos, out_estado_inbox " +
                "FROM reports.fn_registrar_fallo_transitorio_inbox(?, ?, ?, ?, ?)";

        return jdbcTemplate.queryForObject(
                sql,
                (rs, rowNum) -> new TransientFailureResult(
                        rs.getString("out_resultado"),
                        rs.getInt("out_intentos"),
                        rs.getString("out_estado_inbox")
                ),
                eventId,
                leaseToken,
                fenceVersion,
                proximoIntento,
                motivoError
        );
    }

    /**
     * Reclama atómicamente un lote de eventos pendientes de reintento usando FOR UPDATE SKIP LOCKED.
     */
    public List<InboxClaimRecord> reclamarInboxPendientes(
            int batchSize,
            int leaseDurationSeconds,
            String workerId
    ) {
        String sql = "SELECT out_event_id, out_id_recepcion, out_raw_message_bytes, out_canonical_hash, " +
                "out_lease_token, out_fence_version, out_intentos, out_proximo_intento_en " +
                "FROM reports.fn_reclamar_inbox_pendientes(?, ?, ?)";

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new InboxClaimRecord(
                        rs.getObject("out_event_id", UUID.class),
                        rs.getLong("out_id_recepcion"),
                        rs.getBytes("out_raw_message_bytes"),
                        rs.getString("out_canonical_hash"),
                        rs.getObject("out_lease_token", UUID.class),
                        rs.getLong("out_fence_version"),
                        rs.getInt("out_intentos"),
                        rs.getObject("out_proximo_intento_en", OffsetDateTime.class)
                ),
                batchSize,
                leaseDurationSeconds,
                workerId
        );
    }

    /**
     * Reclama recepciones huérfanas que no llegaron a registrar fila en deduplicación.
     */
    public List<OrphanReceptionRecord> reclamarRecepcionesHuerfanas(int batchSize, int antiguedadSegundos) {
        String sql = "SELECT out_id_recepcion, out_received_at, out_event_id_declarado, " +
                "out_raw_message_bytes, out_raw_payload_sha256, out_canonical_hash " +
                "FROM reports.fn_reclamar_recepciones_huerfanas(?, ?)";

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new OrphanReceptionRecord(
                        rs.getLong("out_id_recepcion"),
                        rs.getObject("out_received_at", OffsetDateTime.class),
                        rs.getObject("out_event_id_declarado", UUID.class),
                        rs.getBytes("out_raw_message_bytes"),
                        rs.getString("out_raw_payload_sha256"),
                        rs.getString("out_canonical_hash")
                ),
                batchSize,
                antiguedadSegundos
        );
    }
}
