package pe.gob.pj.ayacucho.reports.persistence.fencing;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Repositorio JDBC para operaciones de lease y control de concurrencia mediante
 * las funciones SECURITY DEFINER de PostgreSQL en el esquema reports.
 */
@Repository
public class LeaseFencingRepository {

    private final JdbcTemplate jdbcTemplate;

    public LeaseFencingRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Registra una trama binaria original en inbox_recepcion_amqp mediante la función segura.
     */
    public long registrarRecepcion(
            OffsetDateTime receivedAt,
            UUID eventIdDeclarado,
            byte[] rawMessageBytes,
            String rawPayloadSha256,
            String jsonEnvelope,
            byte[] canonicalBytes,
            String canonicalHash,
            boolean esValidoEcstV2
    ) {
        String sql = "SELECT reports.fn_registrar_recepcion(?, ?, ?, ?, ?::jsonb, ?, ?, ?)";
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
                esValidoEcstV2
        );
        return idRecepcion != null ? idRecepcion : 0L;
    }

    /**
     * Adquiere o recupera atómicamente un lease para un event_id.
     */
    public LeaseAcquisitionResult adquirirLease(
            UUID eventId,
            long idRecepcion,
            OffsetDateTime receivedAt,
            String canonicalHash,
            int leaseDurationSeconds
    ) {
        String sql = "SELECT out_resultado, out_lease_token, out_fence_version, out_estado_inbox, " +
                "out_intentos, out_leased_at, out_lease_expires_at " +
                "FROM reports.fn_adquirir_lease(?, ?, ?, ?, ?)";

        return jdbcTemplate.queryForObject(
                sql,
                (rs, rowNum) -> new LeaseAcquisitionResult(
                        rs.getString("out_resultado"),
                        rs.getObject("out_lease_token", UUID.class),
                        rs.getLong("out_fence_version"),
                        rs.getString("out_estado_inbox"),
                        rs.getInt("out_intentos"),
                        rs.getObject("out_leased_at", OffsetDateTime.class),
                        rs.getObject("out_lease_expires_at", OffsetDateTime.class)
                ),
                eventId,
                idRecepcion,
                receivedAt,
                canonicalHash,
                leaseDurationSeconds
        );
    }

    /**
     * Transiciona atómicamente el estado del evento validando fencing token y estado previo.
     */
    public boolean transicionarInbox(
            UUID eventId,
            UUID expectedLeaseToken,
            long expectedFenceVersion,
            String expectedEstado,
            String nuevoEstado,
            String canonicalHash
    ) {
        String sql = "SELECT reports.fn_transicionar_inbox(?, ?, ?, ?, ?, ?)";
        Boolean resultado = jdbcTemplate.queryForObject(
                sql,
                Boolean.class,
                eventId,
                expectedLeaseToken,
                expectedFenceVersion,
                expectedEstado,
                nuevoEstado,
                canonicalHash
        );
        return Boolean.TRUE.equals(resultado);
    }

    /**
     * Confirma la finalización exitosa del procesamiento (transición a PROCESADO)
     * validando estrictamente el lease_token y fence_version.
     */
    public boolean confirmarEvento(
            UUID eventId,
            UUID leaseToken,
            long fenceVersion
    ) {
        String sql = "SELECT reports.fn_confirmar_evento(?, ?, ?)";
        Boolean resultado = jdbcTemplate.queryForObject(
                sql,
                Boolean.class,
                eventId,
                leaseToken,
                fenceVersion
        );
        return Boolean.TRUE.equals(resultado);
    }

    /**
     * Renueva la vigencia de un lease activo (heartbeat).
     */
    public boolean renovarLease(
            UUID eventId,
            UUID leaseToken,
            long fenceVersion,
            int extensionSeconds
    ) {
        String sql = "SELECT reports.fn_renovar_lease(?, ?, ?, ?)";
        Boolean resultado = jdbcTemplate.queryForObject(
                sql,
                Boolean.class,
                eventId,
                leaseToken,
                fenceVersion,
                extensionSeconds
        );
        return Boolean.TRUE.equals(resultado);
    }
}
