package pe.gob.pj.ayacucho.reports.persistence.candidate;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.UUID;

/**
 * Repositorio para la inserción y validación causal de eventos candidatos
 * utilizando la función segura reports.fn_registrar_candidato.
 */
@Repository
public class CandidateRepository {

    private final JdbcTemplate jdbcTemplate;

    public CandidateRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Registra un candidato detectando activamente colisiones causales sobre (aggregate_type, aggregate_id, aggregate_version).
     */
    public CandidateRegistrationResult registrarCandidato(
            UUID eventId,
            String aggregateType,
            String aggregateId,
            long aggregateVersion,
            String payloadJson,
            String canonicalHash,
            int byteLength
    ) {
        String sql = "SELECT out_resultado, out_id_candidato FROM reports.fn_registrar_candidato(?, ?, ?, ?, ?::jsonb, ?, ?)";
        return jdbcTemplate.queryForObject(
                sql,
                (rs, rowNum) -> new CandidateRegistrationResult(
                        rs.getString("out_resultado"),
                        rs.getObject("out_id_candidato", Long.class)
                ),
                eventId,
                aggregateType,
                aggregateId,
                aggregateVersion,
                payloadJson,
                canonicalHash,
                byteLength
        );
    }
}
