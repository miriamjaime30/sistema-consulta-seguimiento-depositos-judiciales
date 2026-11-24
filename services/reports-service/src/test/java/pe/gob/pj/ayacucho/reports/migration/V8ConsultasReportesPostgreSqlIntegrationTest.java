package pe.gob.pj.ayacucho.reports.migration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.reports.AbstractPostgreSqlIntegrationTest;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas de Integración PostgreSQL 16: Migración V8 y Funciones SECURITY DEFINER")
class V8ConsultasReportesPostgreSqlIntegrationTest extends AbstractPostgreSqlIntegrationTest {

    private Connection createConnectionAs(String user, String pass) throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), user, pass);
    }

    @Test
    @Order(1)
    @DisplayName("1. Todas las funciones V8 pertenecen a reports_owner y son SECURITY DEFINER con search_path seguro")
    void test01_funcionesV8SonSecurityDefinerConSearchPathSeguro() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        String sql = """
            SELECT
                p.proname,
                r.rolname AS owner,
                p.prosecdef,
                p.proconfig
            FROM pg_proc p
            JOIN pg_namespace n ON n.oid = p.pronamespace
            JOIN pg_roles r ON r.oid = p.proowner
            WHERE n.nspname = 'reports'
              AND p.proname IN (
                  'fn_consultar_timeline_expediente',
                  'fn_consultar_resumen_expediente',
                  'fn_consultar_estado_evento',
                  'fn_consultar_metricas_anomalias'
              );
            """;

        try (Connection conn = createConnectionAs("postgres", "postgres_test_pass");
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            int count = 0;
            while (rs.next()) {
                count++;
                String proname = rs.getString("proname");
                String owner = rs.getString("owner");
                boolean prosecdef = rs.getBoolean("prosecdef");
                String[] proconfig = (String[]) rs.getArray("proconfig").getArray();

                assertThat(owner).as("Función %s debe pertenecer a reports_owner", proname).isEqualTo("reports_owner");
                assertThat(prosecdef).as("Función %s debe ser SECURITY DEFINER", proname).isTrue();
                assertThat(proconfig).as("Función %s debe fijar search_path", proname)
                        .contains("search_path=pg_catalog, reports");
            }
            assertThat(count).as("Deben existir las 4 funciones V8").isEqualTo(4);
        }
    }

    @Test
    @Order(2)
    @DisplayName("2. reports_app no tiene permisos directos de SELECT sobre evento_candidato ni anomalia_evento")
    void test02_reportsAppNoTieneSelectDirecto() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        try (Connection conn = createConnectionAs("reports_app", "app_pass");
             Statement stmt = conn.createStatement()) {

            assertThatThrownBy(() -> stmt.executeQuery("SELECT * FROM reports.evento_candidato LIMIT 1"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            assertThatThrownBy(() -> stmt.executeQuery("SELECT * FROM reports.anomalia_evento LIMIT 1"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            assertThatThrownBy(() -> stmt.executeQuery("SELECT * FROM reports.inbox_deduplicacion LIMIT 1"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");
        }
    }

    @Test
    @Order(3)
    @DisplayName("3. reports_app puede ejecutar fn_consultar_timeline_expediente con ordenamiento causal determinista")
    void test03_reportsAppEjecutaTimelineConOrdenamientoCausal() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        long expedienteId = 555L;

        // Insertar datos sintéticos como reports_owner
        try (Connection conn = createConnectionAs("reports_migrator", "migrator_pass");
             Statement stmt = conn.createStatement()) {

            stmt.execute("SET ROLE reports_owner;");

            // Insertar versiones desordenadas intencionalmente en tiempo de inserción
            // Versión 2 primero, luego Versión 1, luego Versión 3
            stmt.execute(String.format("""
                INSERT INTO reports.evento_candidato (
                    event_id, aggregate_type, aggregate_id, aggregate_version, payload,
                    canonical_hash, byte_length, causal_status
                ) VALUES
                ('%s', 'expediente', '%d', 2, '{"numeroExpediente":"00555-2026","codigoDistritoJudicial":"AYACUCHO","tipoOrgano":"JUZGADO_ESPECIALIZADO","especialidad":"CIVIL","numeroJuzgado":"1","estado":"AUDIENCIA","materia":"CIVIL","fechaRegistro":"2026-11-20T10:00:00Z","fechaActualizacion":"2026-11-21T10:00:00Z"}'::jsonb, '%s', 100, 'PENDIENTE'),
                ('%s', 'expediente', '%d', 1, '{"numeroExpediente":"00555-2026","codigoDistritoJudicial":"AYACUCHO","tipoOrgano":"JUZGADO_ESPECIALIZADO","especialidad":"CIVIL","numeroJuzgado":"1","estado":"TRAMITE","materia":"CIVIL","fechaRegistro":"2026-11-20T10:00:00Z","fechaActualizacion":"2026-11-20T10:00:00Z"}'::jsonb, '%s', 100, 'PENDIENTE'),
                ('%s', 'expediente', '%d', 3, '{"numeroExpediente":"00555-2026","codigoDistritoJudicial":"AYACUCHO","tipoOrgano":"JUZGADO_ESPECIALIZADO","especialidad":"CIVIL","numeroJuzgado":"1","estado":"SENTENCIA","materia":"CIVIL","fechaRegistro":"2026-11-20T10:00:00Z","fechaActualizacion":"2026-11-22T10:00:00Z"}'::jsonb, '%s', 100, 'PENDIENTE');
                """,
                    UUID.randomUUID(), expedienteId, "b".repeat(64),
                    UUID.randomUUID(), expedienteId, "a".repeat(64),
                    UUID.randomUUID(), expedienteId, "c".repeat(64)
            ));
            stmt.execute("RESET ROLE;");
        }

        // Consultar como reports_app y verificar ordenamiento estricto por aggregate_version ASC
        try (Connection conn = createConnectionAs("reports_app", "app_pass");
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_timeline_expediente(?);")) {

            ps.setLong(1, expedienteId);
            try (ResultSet rs = ps.executeQuery()) {
                // Fila 1: versión 1
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("aggregate_version")).isEqualTo(1L);
                assertThat(rs.getString("estado")).isEqualTo("TRAMITE");

                // Fila 2: versión 2
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("aggregate_version")).isEqualTo(2L);
                assertThat(rs.getString("estado")).isEqualTo("AUDIENCIA");

                // Fila 3: versión 3
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("aggregate_version")).isEqualTo(3L);
                assertThat(rs.getString("estado")).isEqualTo("SENTENCIA");

                assertThat(rs.next()).isFalse();
            }
        }
    }

    @Test
    @Order(4)
    @DisplayName("4. reports_app ejecuta fn_consultar_resumen_expediente detectando historial completo y anomalías")
    void test04_reportsAppEjecutaResumenExpediente() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        long expedienteId = 555L;

        try (Connection conn = createConnectionAs("reports_app", "app_pass");
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_resumen_expediente(?);")) {

            ps.setLong(1, expedienteId);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("expediente_id")).isEqualTo(expedienteId);
                assertThat(rs.getString("estado_actual")).isEqualTo("SENTENCIA");
                assertThat(rs.getLong("ultima_version")).isEqualTo(3L);
                assertThat(rs.getLong("total_versiones")).isEqualTo(3L);
                assertThat(rs.getLong("primera_version")).isEqualTo(1L);
                assertThat(rs.getBoolean("es_historial_completo")).isTrue();
                assertThat(rs.getBoolean("tiene_anomalias")).isFalse();
                assertThat(rs.next()).isFalse();
            }
        }
    }

    @Test
    @Order(5)
    @DisplayName("5. Validación de parámetros en funciones V8 arroja excepción 22023 ante entradas inválidas")
    void test05_validacionParametrosInvalidadosArroja22023() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        try (Connection conn = createConnectionAs("reports_app", "app_pass")) {
            try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_timeline_expediente(0);")) {
                assertThatThrownBy(ps::executeQuery)
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("22023"));
            }

            try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_resumen_expediente(-1);")) {
                assertThatThrownBy(ps::executeQuery)
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("22023"));
            }

            try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_estado_evento(NULL);")) {
                assertThatThrownBy(ps::executeQuery)
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("22023"));
            }
        }
    }
}
