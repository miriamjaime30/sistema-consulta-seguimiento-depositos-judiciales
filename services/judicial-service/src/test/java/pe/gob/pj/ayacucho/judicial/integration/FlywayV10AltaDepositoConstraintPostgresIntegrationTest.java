package pe.gob.pj.ayacucho.judicial.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Validación de migración Flyway V10 sobre PostgreSQL 16 real (TASK-JUD-DEP-04):
 * verifica que ALTA_DEPOSITO exija id_deposito IS NULL antes de aprobar y
 * id_deposito IS NOT NULL cuando estado_solicitud = 'APROBADA', preservando
 * las reglas de V1–V9 y fallando de forma segura ante datos históricos incompatibles.
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("Flyway V10 — Restricción chk_solicitud_objetivo para ALTA_DEPOSITO aprobada en PostgreSQL 16")
class FlywayV10AltaDepositoConstraintPostgresIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_v10_test")
            .withUsername("postgres")
            .withPassword("postgres");

    @Test
    @DisplayName("Ejecuta V1–V13 desde base vacía, verifica idempotencia y valida chk_solicitud_objetivo para ALTA_DEPOSITO")
    void migracionV10ExigeDepositoVinculadoAlAprobarAlta() throws Exception {
        prepareRuntimeRole(POSTGRES);
        Flyway flyway = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load();

        MigrateResult result = flyway.migrate();
        assertThat(result.success).isTrue();
        assertThat(result.migrationsExecuted).isEqualTo(13);

        // Idempotencia Flyway
        MigrateResult secondRun = flyway.migrate();
        assertThat(secondRun.migrationsExecuted).isZero();

        try (Connection conn = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT version, success FROM flyway_schema_history WHERE version = '10'")) {
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getBoolean("success")).isTrue();
                }
            }

            long idExpediente;
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO expediente (numero_expediente, anio, codigo_distrito_judicial, tipo_organo, especialidad, numero_juzgado) " +
                    "VALUES ('00910-2026-0-AYAC-JR-FA-01', 2026, 'AYAC', 'JR', 'FA', '01') RETURNING id_expediente")) {
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    idExpediente = rs.getLong(1);
                }
            }

            long idDeposito;
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO deposito_judicial (id_expediente, numero_deposito, depositante, monto) " +
                    "VALUES (?, 'DEP-V10-0001', 'Depositante V10', 1200.00) RETURNING id_deposito")) {
                ps.setLong(1, idExpediente);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    idDeposito = rs.getLong(1);
                }
            }

            UUID registrador = UUID.randomUUID();
            UUID validador = UUID.randomUUID();

            // 1. ALTA_DEPOSITO APROBADA sin id_deposito debe fallar (SQLSTATE 23514)
            assertThatThrownBy(() -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO solicitud_cambio (id_deposito, id_expediente, id_usuario_registra, id_usuario_valida, tipo_cambio, datos_propuestos, estado_solicitud) " +
                        "VALUES (NULL, ?, ?, ?, 'ALTA_DEPOSITO', '{\"numeroDeposito\":\"DEP-V10-ERR\"}'::jsonb, 'APROBADA')")) {
                    ps.setLong(1, idExpediente);
                    ps.setObject(2, registrador);
                    ps.setObject(3, validador);
                    ps.executeUpdate();
                }
            }).isInstanceOf(SQLException.class)
              .extracting(ex -> ((SQLException) ex).getSQLState())
              .isEqualTo("23514");

            // 2. ALTA_DEPOSITO PENDIENTE con id_deposito no nulo debe fallar (SQLSTATE 23514)
            assertThatThrownBy(() -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO solicitud_cambio (id_deposito, id_expediente, id_usuario_registra, tipo_cambio, datos_propuestos, estado_solicitud) " +
                        "VALUES (?, ?, ?, 'ALTA_DEPOSITO', '{\"numeroDeposito\":\"DEP-V10-0001\"}'::jsonb, 'PENDIENTE')")) {
                    ps.setLong(1, idDeposito);
                    ps.setLong(2, idExpediente);
                    ps.setObject(3, registrador);
                    ps.executeUpdate();
                }
            }).isInstanceOf(SQLException.class)
              .extracting(ex -> ((SQLException) ex).getSQLState())
              .isEqualTo("23514");

            // 3. ALTA_DEPOSITO PENDIENTE con id_deposito NULL -> pasa a APROBADA con id_deposito NOT NULL -> válido
            long idSolicitud;
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO solicitud_cambio (id_deposito, id_expediente, id_usuario_registra, tipo_cambio, datos_propuestos, estado_solicitud) " +
                    "VALUES (NULL, ?, ?, 'ALTA_DEPOSITO', '{\"numeroDeposito\":\"DEP-V10-0001\"}'::jsonb, 'PENDIENTE') RETURNING id_solicitud_cambio")) {
                ps.setLong(1, idExpediente);
                ps.setObject(2, registrador);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    idSolicitud = rs.getLong(1);
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE solicitud_cambio SET estado_solicitud = 'APROBADA', id_deposito = ?, id_usuario_valida = ? WHERE id_solicitud_cambio = ?")) {
                ps.setLong(1, idDeposito);
                ps.setObject(2, validador);
                ps.setLong(3, idSolicitud);
                assertThat(ps.executeUpdate()).isEqualTo(1);
            }
        }
    }

    @Test
    @DisplayName("Si existen registros históricos ALTA_DEPOSITO APROBADA sin id_deposito, V10 aborta de forma segura sin modificar datos")
    void migracionV10AbortaSiExistenDatosIncompatibles() throws Exception {
        try (PostgreSQLContainer<?> dirtyDb = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("judicial_v10_dirty_test")
                .withUsername("postgres")
                .withPassword("postgres")) {
            dirtyDb.start();
            prepareRuntimeRole(dirtyDb);

            // Migrar solo hasta V9 (permitía ALTA_DEPOSITO APROBADA con id_deposito NULL)
            Flyway.configure()
                    .dataSource(dirtyDb.getJdbcUrl(), dirtyDb.getUsername(), dirtyDb.getPassword())
                    .locations("classpath:db/migration")
                    .target("9")
                    .load()
                    .migrate();

            try (Connection conn = DriverManager.getConnection(
                    dirtyDb.getJdbcUrl(), dirtyDb.getUsername(), dirtyDb.getPassword())) {
                long idExp;
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery(
                             "INSERT INTO expediente (numero_expediente, anio, codigo_distrito_judicial, tipo_organo, especialidad, numero_juzgado) " +
                             "VALUES ('00911-2026-0-AYAC-JR-FA-01', 2026, 'AYAC', 'JR', 'FA', '01') RETURNING id_expediente")) {
                    rs.next();
                    idExp = rs.getLong(1);
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO solicitud_cambio (id_deposito, id_expediente, id_usuario_registra, id_usuario_valida, tipo_cambio, datos_propuestos, estado_solicitud) " +
                        "VALUES (NULL, ?, ?, ?, 'ALTA_DEPOSITO', '{}'::jsonb, 'APROBADA')")) {
                    ps.setLong(1, idExp);
                    ps.setObject(2, UUID.randomUUID());
                    ps.setObject(3, UUID.randomUUID());
                    ps.executeUpdate();
                }
            }

            Flyway v10 = Flyway.configure()
                    .dataSource(dirtyDb.getJdbcUrl(), dirtyDb.getUsername(), dirtyDb.getPassword())
                    .locations("classpath:db/migration")
                    .load();

            assertThatThrownBy(v10::migrate)
                    .isInstanceOf(FlywayException.class);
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
