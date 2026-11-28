package pe.gob.pj.ayacucho.judicial.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Validación de migración Flyway V8 sobre PostgreSQL 16 real desde base vacía (TASK-GLOBAL-02-FIX-02).
 * Verifica la creación efectiva del índice parcial covering idx_solicitud_pendiente_fecha_id
 * en public.solicitud_cambio sin errores de migración y con idempotencia Flyway.
 */
@Testcontainers
@DisplayName("Flyway V8 — Validación de índice parcial idx_solicitud_pendiente_fecha_id en PostgreSQL 16")
class FlywayV8PartialIndexPostgresIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("judicial_v8_test")
        .withUsername("postgres")
        .withPassword("postgres");

    @Test
    @DisplayName("Ejecuta V1–V13 desde base vacía y verifica nombre, esquema, columnas, INCLUDE y WHERE del índice parcial")
    void migracionV8CreaIndiceParcialCoveringEnPublicSolicitudCambio() throws Exception {
        prepareRuntimeRole(POSTGRES);
        Flyway flyway = Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .locations("classpath:db/migration")
            .load();

        MigrateResult result = flyway.migrate();
        assertThat(result.success).isTrue();
        assertThat(result.migrationsExecuted).isEqualTo(13);

        // Idempotencia: segunda corrida no ejecuta migraciones pendientes
        MigrateResult secondRun = flyway.migrate();
        assertThat(secondRun.migrationsExecuted).isZero();

        try (Connection conn = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {

            // 1. Verificar registro exitoso de V8 en flyway_schema_history
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT version, description, success FROM flyway_schema_history WHERE version = '8'")) {
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getBoolean("success")).isTrue();
                }
            }

            // 2. Verificar existencia en pg_indexes (esquema public, tabla solicitud_cambio)
            String indexDef = null;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT schemaname, tablename, indexname, indexdef " +
                    "FROM pg_indexes " +
                    "WHERE schemaname = 'public' " +
                    "  AND tablename = 'solicitud_cambio' " +
                    "  AND indexname = 'idx_solicitud_pendiente_fecha_id'")) {
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("schemaname")).isEqualTo("public");
                    assertThat(rs.getString("tablename")).isEqualTo("solicitud_cambio");
                    assertThat(rs.getString("indexname")).isEqualTo("idx_solicitud_pendiente_fecha_id");
                    indexDef = rs.getString("indexdef");
                }
            }

            assertThat(indexDef)
                .isNotNull()
                .contains("ON public.solicitud_cambio")
                .contains("(fecha_registro, id_solicitud_cambio)")
                .contains("INCLUDE (tipo_cambio)")
                .contains("WHERE ((estado_solicitud)::text = 'PENDIENTE'::text)");

            // 3. Verificar columnas clave (nkeyatts = 2) + INCLUDE (natts = 3) y predicado en catálogo pg_index
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                     "SELECT i.indnatts, i.indnkeyatts, pg_get_expr(i.indpred, i.indrelid) AS pred " +
                     "FROM pg_index i " +
                     "JOIN pg_class c ON c.oid = i.indexrelid " +
                     "JOIN pg_namespace n ON n.oid = c.relnamespace " +
                     "WHERE n.nspname = 'public' AND c.relname = 'idx_solicitud_pendiente_fecha_id'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt("indnkeyatts")).isEqualTo(2);
                assertThat(rs.getInt("indnatts")).isEqualTo(3);
                assertThat(rs.getString("pred")).contains("PENDIENTE");
            }
        }
    }

    private static void prepareRuntimeRole(PostgreSQLContainer<?> database) throws SQLException {
        if (!database.isRunning()) database.start();
        try (Connection connection = DriverManager.getConnection(
                database.getJdbcUrl(), database.getUsername(), database.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE ROLE judicial_app NOLOGIN");
        }
    }
}
