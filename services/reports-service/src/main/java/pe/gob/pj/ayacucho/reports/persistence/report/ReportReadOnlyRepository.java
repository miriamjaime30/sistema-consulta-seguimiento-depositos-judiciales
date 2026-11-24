package pe.gob.pj.ayacucho.reports.persistence.report;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.reports.dto.AnomalyMetricsResponseDto;
import pe.gob.pj.ayacucho.reports.dto.EventStatusResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteResumenResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteVersionDto;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repositorio de sólo lectura que invoca exclusivamente las funciones SECURITY DEFINER
 * de la migración V8, preservando el principio de mínimo privilegio sin SELECT directo para reports_app.
 */
@Repository
public class ReportReadOnlyRepository {

    private final JdbcTemplate jdbcTemplate;

    public ReportReadOnlyRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<ExpedienteVersionDto> consultarTimelineExpediente(long expedienteId) {
        String sql = """
            SELECT
                aggregate_version,
                numero_expediente,
                distrito_judicial,
                tipo_organo,
                especialidad,
                numero_juzgado,
                estado,
                materia,
                fecha_registro,
                fecha_actualizacion,
                causal_status
            FROM reports.fn_consultar_timeline_expediente(?)
            """;

        return jdbcTemplate.query(sql, (rs, rowNum) -> mapVersionDto(rs), expedienteId);
    }

    public Optional<ExpedienteResumenResponseDto> consultarResumenExpediente(long expedienteId) {
        String sql = """
            SELECT
                expediente_id,
                numero_expediente,
                distrito_judicial,
                tipo_organo,
                especialidad,
                numero_juzgado,
                estado_actual,
                materia,
                fecha_registro,
                fecha_ultima_actualizacion,
                ultima_version,
                total_versiones,
                primera_version,
                es_historial_completo,
                tiene_anomalias
            FROM reports.fn_consultar_resumen_expediente(?)
            """;

        try {
            ExpedienteResumenResponseDto dto = jdbcTemplate.queryForObject(
                    sql,
                    (rs, rowNum) -> new ExpedienteResumenResponseDto(
                            rs.getLong("expediente_id"),
                            rs.getString("numero_expediente"),
                            rs.getString("distrito_judicial"),
                            rs.getString("tipo_organo"),
                            rs.getString("especialidad"),
                            rs.getString("numero_juzgado"),
                            rs.getString("estado_actual"),
                            rs.getString("materia"),
                            toInstant(rs.getTimestamp("fecha_registro")),
                            toInstant(rs.getTimestamp("fecha_ultima_actualizacion")),
                            rs.getLong("ultima_version"),
                            rs.getLong("total_versiones"),
                            rs.getLong("primera_version"),
                            rs.getBoolean("es_historial_completo"),
                            rs.getBoolean("tiene_anomalias")
                    ),
                    expedienteId
            );
            return Optional.ofNullable(dto);
        } catch (EmptyResultDataAccessException e) {
            return Optional.empty();
        }
    }

    public Optional<EventStatusResponseDto> consultarEstadoEvento(UUID eventId) {
        String sql = """
            SELECT
                event_id,
                estado_inbox,
                aggregate_type,
                aggregate_id,
                aggregate_version,
                primer_intento,
                ultimo_intento,
                total_intentos,
                posee_anomalia,
                tipo_anomalia,
                severidad_anomalia
            FROM reports.fn_consultar_estado_evento(?)
            """;

        try {
            EventStatusResponseDto dto = jdbcTemplate.queryForObject(
                    sql,
                    (rs, rowNum) -> new EventStatusResponseDto(
                            rs.getObject("event_id", UUID.class),
                            rs.getString("estado_inbox"),
                            rs.getString("aggregate_type"),
                            rs.getString("aggregate_id"),
                            rs.getObject("aggregate_version", Long.class),
                            toInstant(rs.getTimestamp("primer_intento")),
                            toInstant(rs.getTimestamp("ultimo_intento")),
                            rs.getObject("total_intentos", Integer.class),
                            rs.getBoolean("posee_anomalia"),
                            rs.getString("tipo_anomalia"),
                            rs.getString("severidad_anomalia")
                    ),
                    eventId
            );
            return Optional.ofNullable(dto);
        } catch (EmptyResultDataAccessException e) {
            return Optional.empty();
        }
    }

    public AnomalyMetricsResponseDto consultarMetricasAnomalias() {
        String sql = """
            SELECT
                total_anomalias,
                anomalias_abiertas,
                anomalias_en_analisis,
                anomalias_resueltas,
                anomalias_descartadas,
                anomalias_criticas,
                anomalias_altas,
                anomalias_medias,
                anomalias_bajas
            FROM reports.fn_consultar_metricas_anomalias()
            """;

        return jdbcTemplate.queryForObject(
                sql,
                (rs, rowNum) -> new AnomalyMetricsResponseDto(
                        rs.getLong("total_anomalias"),
                        rs.getLong("anomalias_abiertas"),
                        rs.getLong("anomalias_en_analisis"),
                        rs.getLong("anomalias_resueltas"),
                        rs.getLong("anomalias_descartadas"),
                        rs.getLong("anomalias_criticas"),
                        rs.getLong("anomalias_altas"),
                        rs.getLong("anomalias_medias"),
                        rs.getLong("anomalias_bajas")
                )
        );
    }

    private ExpedienteVersionDto mapVersionDto(ResultSet rs) throws SQLException {
        return new ExpedienteVersionDto(
                rs.getLong("aggregate_version"),
                rs.getString("numero_expediente"),
                rs.getString("distrito_judicial"),
                rs.getString("tipo_organo"),
                rs.getString("especialidad"),
                rs.getString("numero_juzgado"),
                rs.getString("estado"),
                rs.getString("materia"),
                toInstant(rs.getTimestamp("fecha_registro")),
                toInstant(rs.getTimestamp("fecha_actualizacion")),
                rs.getString("causal_status")
        );
    }

    private Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }
}
