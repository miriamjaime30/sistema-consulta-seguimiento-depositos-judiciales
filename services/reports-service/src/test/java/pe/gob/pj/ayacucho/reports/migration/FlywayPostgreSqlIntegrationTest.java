package pe.gob.pj.ayacucho.reports.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pruebas de integración reales contra PostgreSQL 16 aislado utilizando
 * Testcontainers.
 * <p>
 * Verifica los criterios obligatorios de persistencia para
 * TASK-JUD-06-E-02-VERIFY-01.
 * Si Docker no se encuentra activo en el entorno de ejecución, la prueba se
 * omite de forma segura.
 */
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas de Integración Flyway V1-V7 contra PostgreSQL 16 Real (Testcontainers)")
class FlywayPostgreSqlIntegrationTest {

        @Container
        private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
                        .withDatabaseName("reports_test_db")
                        .withUsername("postgres")
                        .withPassword("postgres_test_pass");

        private static Flyway flyway;

        @BeforeAll
        static void setUpEnvironmentAndRoles() throws Exception {
                if (!postgres.isRunning()) {
                        return;
                }

                // 1. Crear roles de seguridad en PostgreSQL 16 antes de las migraciones
                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                                Statement stmt = conn.createStatement()) {

                        stmt.execute("DO $$\n" +
                                        "BEGIN\n" +
                                        "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_owner') THEN\n"
                                        +
                                        "        CREATE ROLE reports_owner NOLOGIN;\n" +
                                        "    END IF;\n" +
                                        "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_migrator') THEN\n"
                                        +
                                        "        CREATE ROLE reports_migrator WITH LOGIN PASSWORD 'migrator_pass' IN ROLE reports_owner;\n"
                                        +
                                        "    END IF;\n" +
                                        "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_app') THEN\n"
                                        +
                                        "        CREATE ROLE reports_app WITH LOGIN PASSWORD 'app_pass' NOCREATEDB;\n" +
                                        "    END IF;\n" +
                                        "END\n" +
                                        "$$;\n" +
                                        "GRANT CONNECT, CREATE ON DATABASE " + postgres.getDatabaseName()
                                        + " TO reports_owner;\n" +
                                        "GRANT CONNECT, CREATE ON DATABASE " + postgres.getDatabaseName()
                                        + " TO reports_migrator;\n" +
                                        "GRANT CONNECT ON DATABASE " + postgres.getDatabaseName() + " TO reports_app;\n"
                                        +
                                        "CREATE SCHEMA IF NOT EXISTS reports AUTHORIZATION reports_owner;");
                }

                // 2. Configurar Flyway conectado como reports_migrator
                flyway = Flyway.configure()
                                .dataSource(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass")
                                .schemas("reports")
                                .locations("classpath:db/migration")
                                .cleanDisabled(false)
                                .baselineOnMigrate(false)
                                .load();
        }

        @Test
        @Order(1)
        @DisplayName("1. Flyway aplica V1–V8 desde una base limpia")
        void test01_flywayAppliesAllMigrations() {
                int applied = flyway.migrate().migrationsExecuted;
                assertThat(applied).isEqualTo(8);
        }

        @Test
        @Order(2)
        @DisplayName("2. Flyway registra correctamente el historial de migraciones de forma idempotente")
        void test02_flywayHistoryRecordedCorrectly() {
                MigrationInfo[] applied = flyway.info().applied();
                assertThat(applied).hasSize(8);
                assertThat(applied[0].getVersion().getVersion()).isEqualTo("1");
                assertThat(applied[1].getVersion().getVersion()).isEqualTo("2");
                assertThat(applied[2].getVersion().getVersion()).isEqualTo("3");
                assertThat(applied[3].getVersion().getVersion()).isEqualTo("4");
                assertThat(applied[4].getVersion().getVersion()).isEqualTo("5");
                assertThat(applied[5].getVersion().getVersion()).isEqualTo("6");
                assertThat(applied[6].getVersion().getVersion()).isEqualTo("7");
                assertThat(applied[7].getVersion().getVersion()).isEqualTo("8");
        }

        @Test
        @Order(3)
        @DisplayName("3. Las migraciones se ejecutan bajo el rol esperado y el esquema pertenece a reports_owner")
        void test03_schemaOwnerIsReportsOwner() throws Exception {
                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                                PreparedStatement ps = conn.prepareStatement(
                                                "SELECT r.rolname FROM pg_namespace n JOIN pg_roles r ON n.nspowner = r.oid WHERE n.nspname = 'reports'")) {
                        ResultSet rs = ps.executeQuery();
                        assertThat(rs.next()).isTrue();
                        assertThat(rs.getString("rolname")).isEqualTo("reports_owner");
                }
        }

        @Test
        @Order(4)
        @DisplayName("4. La tabla de recepción admite bytes binarios arbitrarios (BYTEA)")
        void test04_receptionAdmitsArbitraryBinaryBytes() throws Exception {
                byte[] arbitraryBytes = new byte[] { 0x00, (byte) 0xFF, 0x41, 0x42, (byte) 0xFE, 0x12, 0x34 };
                String rawSha256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
                OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
                                PreparedStatement ps = conn.prepareStatement(
                                                "INSERT INTO reports.inbox_recepcion_amqp " +
                                                                "(received_at, raw_message_bytes, raw_payload_sha256) "
                                                                +
                                                                "VALUES (?, ?, ?) RETURNING id_recepcion")) {
                        ps.setObject(1, now);
                        ps.setBytes(2, arbitraryBytes);
                        ps.setString(3, rawSha256);

                        ResultSet rs = ps.executeQuery();
                        assertThat(rs.next()).isTrue();
                        long idRecepcion = rs.getLong("id_recepcion");
                        assertThat(idRecepcion).isPositive();
                }
        }

        @Test
        @Order(5)
        @DisplayName("5. La tabla particionada acepta inserciones en la partición DEFAULT")
        void test05_partitionAcceptsInsertionInDefault() throws Exception {
                OffsetDateTime farFuture = OffsetDateTime.parse("2035-12-31T23:59:59.999999Z");
                byte[] payload = "{\"test\":\"future\"}".getBytes(StandardCharsets.UTF_8);
                String dummyHash = "a".repeat(64);

                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
                                PreparedStatement ps = conn.prepareStatement(
                                                "INSERT INTO reports.inbox_recepcion_amqp " +
                                                                "(received_at, raw_message_bytes, raw_payload_sha256) "
                                                                +
                                                                "VALUES (?, ?, ?) RETURNING id_recepcion")) {
                        ps.setObject(1, farFuture);
                        ps.setBytes(2, payload);
                        ps.setString(3, dummyHash);

                        ResultSet rs = ps.executeQuery();
                        assertThat(rs.next()).isTrue();
                        assertThat(rs.getLong("id_recepcion")).isPositive();
                }
        }

        @Test
        @Order(6)
        @DisplayName("6. La deduplicación impide duplicar event_id (Primary Key constraint)")
        void test06_deduplicationPreventsDuplicateEventId() throws Exception {
                UUID eventId = UUID.randomUUID();
                OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
                UUID leaseToken = UUID.randomUUID();

                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
                                PreparedStatement ps = conn.prepareStatement(
                                                "INSERT INTO reports.inbox_deduplicacion " +
                                                                "(event_id, id_recepcion, received_at, estado_inbox, lease_token, leased_at, first_received_at) "
                                                                +
                                                                "VALUES (?, ?, ?, 'RESERVADO', ?, ?, ?)")) {
                        ps.setObject(1, eventId);
                        ps.setLong(2, 1L);
                        ps.setObject(3, now);
                        ps.setObject(4, leaseToken);
                        ps.setObject(5, now);
                        ps.setObject(6, now);
                        ps.executeUpdate();

                        // Intento duplicado debe fallar con violación de PK
                        assertThatThrownBy(ps::executeUpdate)
                                        .isInstanceOf(SQLException.class)
                                        .hasMessageContaining("inbox_deduplicacion_pkey");
                }
        }

        @Test
        @Order(7)
        @DisplayName("7. canonical_hash puede permanecer NULL únicamente durante RESERVADO")
        void test07_canonicalHashNullabilityRestrictedToReservado() throws Exception {
                UUID eventId = UUID.randomUUID();
                OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
                UUID leaseToken = UUID.randomUUID();

                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
                                PreparedStatement ps = conn.prepareStatement(
                                                "INSERT INTO reports.inbox_deduplicacion " +
                                                                "(event_id, id_recepcion, received_at, estado_inbox, canonical_hash, lease_token, leased_at, first_received_at) "
                                                                +
                                                                "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {

                        // Caso 1: RESERVADO con canonical_hash NULL -> ÉXITO
                        ps.setObject(1, eventId);
                        ps.setLong(2, 2L);
                        ps.setObject(3, now);
                        ps.setString(4, "RESERVADO");
                        ps.setString(5, null);
                        ps.setObject(6, leaseToken);
                        ps.setObject(7, now);
                        ps.setObject(8, now);
                        int rows = ps.executeUpdate();
                        assertThat(rows).isEqualTo(1);

                        // Caso 2: VALIDADO con canonical_hash NULL -> ERROR CHECK
                        UUID anotherEventId = UUID.randomUUID();
                        ps.setObject(1, anotherEventId);
                        ps.setString(4, "VALIDADO");
                        ps.setString(5, null);

                        assertThatThrownBy(ps::executeUpdate)
                                        .isInstanceOf(SQLException.class)
                                        .hasMessageContaining("chk_inbox_dedup_hash_nullability");
                }
        }

        @Test
        @Order(8)
        @DisplayName("8. Los estados inválidos en deduplicación son rechazados por CHECK")
        void test08_invalidStatesRejected() throws Exception {
                UUID eventId = UUID.randomUUID();
                OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
                                PreparedStatement ps = conn.prepareStatement(
                                                "INSERT INTO reports.inbox_deduplicacion " +
                                                                "(event_id, id_recepcion, received_at, estado_inbox, lease_token, leased_at, first_received_at) "
                                                                +
                                                                "VALUES (?, ?, ?, 'ESTADO_INVALIDO', ?, ?, ?)")) {
                        ps.setObject(1, eventId);
                        ps.setLong(2, 3L);
                        ps.setObject(3, now);
                        ps.setObject(4, UUID.randomUUID());
                        ps.setObject(5, now);
                        ps.setObject(6, now);

                        assertThatThrownBy(ps::executeUpdate)
                                        .isInstanceOf(SQLException.class)
                                        .hasMessageContaining("chk_inbox_dedup_estado");
                }
        }

        @Test
        @Order(9)
        @DisplayName("9. Las restricciones de versiones y contadores funcionan (fence_version >= 1)")
        void test09_counterConstraintsEnforced() throws Exception {
                UUID eventId = UUID.randomUUID();
                OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
                                PreparedStatement ps = conn.prepareStatement(
                                                "INSERT INTO reports.inbox_deduplicacion " +
                                                                "(event_id, id_recepcion, received_at, estado_inbox, lease_token, fence_version, leased_at, first_received_at) "
                                                                +
                                                                "VALUES (?, ?, ?, 'RESERVADO', ?, ?, ?, ?)")) {
                        ps.setObject(1, eventId);
                        ps.setLong(2, 4L);
                        ps.setObject(3, now);
                        ps.setObject(4, UUID.randomUUID());
                        ps.setLong(5, 0L); // Inválido: fence_version < 1
                        ps.setObject(6, now);
                        ps.setObject(7, now);

                        assertThatThrownBy(ps::executeUpdate)
                                        .isInstanceOf(SQLException.class)
                                        .hasMessageContaining("chk_inbox_dedup_fence_pos");
                }
        }

        @Test
        @Order(10)
        @DisplayName("10. Los candidatos rechazan duplicidad de claves (event_id y aggregate_version)")
        void test10_candidateRejectsDuplicateKeys() throws Exception {
                UUID eventId = UUID.randomUUID();
                String aggType = "EXPEDIENTE";
                String aggId = "2024-EXP-001";
                String dummyHash = "b".repeat(64);

                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
                                PreparedStatement ps = conn.prepareStatement(
                                                "INSERT INTO reports.evento_candidato " +
                                                                "(event_id, aggregate_type, aggregate_id, aggregate_version, payload, canonical_hash, byte_length) "
                                                                +
                                                                "VALUES (?, ?, ?, 1, '{\"data\":\"val\"}'::jsonb, ?, 20)")) {
                        ps.setObject(1, eventId);
                        ps.setString(2, aggType);
                        ps.setString(3, aggId);
                        ps.setString(4, dummyHash);
                        ps.executeUpdate();

                        // Intento 1: Mismo event_id
                        PreparedStatement psDupeEvent = conn.prepareStatement(
                                        "INSERT INTO reports.evento_candidato " +
                                                        "(event_id, aggregate_type, aggregate_id, aggregate_version, payload, canonical_hash, byte_length) "
                                                        +
                                                        "VALUES (?, ?, ?, 2, '{\"data\":\"val\"}'::jsonb, ?, 20)");
                        psDupeEvent.setObject(1, eventId);
                        psDupeEvent.setString(2, aggType);
                        psDupeEvent.setString(3, aggId);
                        psDupeEvent.setString(4, dummyHash);

                        assertThatThrownBy(psDupeEvent::executeUpdate)
                                        .isInstanceOf(SQLException.class)
                                        .hasMessageContaining("uq_evento_candidato_event_id");

                        // Intento 2: Misma versión de agregado (Fork / Colisión causal)
                        PreparedStatement psDupeVersion = conn.prepareStatement(
                                        "INSERT INTO reports.evento_candidato " +
                                                        "(event_id, aggregate_type, aggregate_id, aggregate_version, payload, canonical_hash, byte_length) "
                                                        +
                                                        "VALUES (?, ?, ?, 1, '{\"data\":\"val\"}'::jsonb, ?, 20)");
                        psDupeVersion.setObject(1, UUID.randomUUID());
                        psDupeVersion.setString(2, aggType);
                        psDupeVersion.setString(3, aggId);
                        psDupeVersion.setString(4, dummyHash);

                        assertThatThrownBy(psDupeVersion::executeUpdate)
                                        .isInstanceOf(SQLException.class)
                                        .hasMessageContaining("uq_evento_candidato_aggregate_version");
                }
        }

        @Test
        @Order(11)
        @DisplayName("11. Las anomalías admiten event_id NULL para mensajes malformados")
        void test11_anomaliesAdmitNullEventId() throws Exception {
                byte[] malformedBytes = "RAW_GARBAGE_BYTES".getBytes(StandardCharsets.UTF_8);
                String idempotencyKey = "MALFORMED:" + UUID.randomUUID();

                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
                                PreparedStatement ps = conn.prepareStatement(
                                                "INSERT INTO reports.anomalia_evento " +
                                                                "(idempotency_key, event_id, tipo_anomalia, severidad, alcance_anomalia, raw_message_bytes, descripcion_error) "
                                                                +
                                                                "VALUES (?, NULL, 'MALFORMED_JSON', 'ALTA', 'MENSAJE', ?, ?) RETURNING id_anomalia")) {
                        ps.setString(1, idempotencyKey);
                        ps.setBytes(2, malformedBytes);
                        ps.setString(3, "JSON inválido en trama AMQP");

                        ResultSet rs = ps.executeQuery();
                        assertThat(rs.next()).isTrue();
                        assertThat(rs.getLong("id_anomalia")).isPositive();
                }
        }

        @Test
        @Order(12)
        @DisplayName("12. Las claves de idempotencia en anomalías son estrictamente únicas")
        void test12_anomaliesIdempotencyKeyIsUnique() throws Exception {
                String idempotencyKey = "IDEMPOTENT_KEY_" + UUID.randomUUID();

                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
                                PreparedStatement ps = conn.prepareStatement(
                                                "INSERT INTO reports.anomalia_evento " +
                                                                "(idempotency_key, tipo_anomalia, severidad, alcance_anomalia, raw_message_bytes, descripcion_error) "
                                                                +
                                                                "VALUES (?, 'ERROR_TIPO', 'MEDIA', 'EVENTO', 'BYTES'::bytea, 'Error descriptivo')")) {
                        ps.setString(1, idempotencyKey);
                        ps.executeUpdate();

                        // Intento duplicado con la misma clave debe fallar
                        assertThatThrownBy(ps::executeUpdate)
                                        .isInstanceOf(SQLException.class)
                                        .hasMessageContaining("uq_anomalia_evento_idempotency_key");
                }
        }

        @Test
        @Order(13)
        @DisplayName("13. El log de auditoría impide UPDATE y DELETE a nivel de trigger de inmutabilidad (SQLSTATE 55000)")
        void test13_auditLogImmutabilityEnforcedByTrigger() throws Exception {
                UUID operadorId = UUID.randomUUID();
                long auditId;

                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
                                PreparedStatement psInsert = conn.prepareStatement(
                                                "INSERT INTO reports.log_auditoria_operacion " +
                                                                "(operador_id, operacion, entidad_afectada, id_entidad, detalles_json, trace_id) "
                                                                +
                                                                "VALUES (?, 'CONSULTA_TEST', 'INBOX', '1', '{\"accion\":\"test\"}'::jsonb, 'trace-001') RETURNING id_auditoria")) {
                        psInsert.setObject(1, operadorId);
                        ResultSet rs = psInsert.executeQuery();
                        assertThat(rs.next()).isTrue();
                        auditId = rs.getLong("id_auditoria");

                        // Intento de UPDATE debe ser rechazado por el trigger
                        PreparedStatement psUpdate = conn.prepareStatement(
                                        "UPDATE reports.log_auditoria_operacion SET operacion = 'MODIFICADO' WHERE id_auditoria = ?");
                        psUpdate.setLong(1, auditId);
                        assertThatThrownBy(psUpdate::executeUpdate)
                                        .isInstanceOf(SQLException.class)
                                        .hasMessageContaining("estrictamente inmutable");

                        // Intento de DELETE debe ser rechazado por el trigger
                        PreparedStatement psDelete = conn.prepareStatement(
                                        "DELETE FROM reports.log_auditoria_operacion WHERE id_auditoria = ?");
                        psDelete.setLong(1, auditId);
                        assertThatThrownBy(psDelete::executeUpdate)
                                        .isInstanceOf(SQLException.class)
                                        .hasMessageContaining("estrictamente inmutable");
                }
        }

        @Test
        @Order(14)
        @DisplayName("14. El log de auditoría impide TRUNCATE a nivel de trigger de sentencia (SQLSTATE 55000)")
        void test14_auditLogTruncatePreventedByTrigger() throws Exception {
                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
                                Statement stmt = conn.createStatement()) {

                        assertThatThrownBy(() -> stmt.execute("TRUNCATE TABLE reports.log_auditoria_operacion"))
                                        .isInstanceOf(SQLException.class)
                                        .hasMessageContaining("no puede ser truncado");
                }
        }

        @Test
        @Order(15)
        @DisplayName("15. reports_app no puede ejecutar DML directo ni TRUNCATE sobre tablas protegidas")
        void test15_reportsAppCannotExecuteDirectDmlOrTruncate() throws Exception {
                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), "reports_app", "app_pass")) {

                        // Intento INSERT directo
                        try (PreparedStatement ps = conn.prepareStatement(
                                        "INSERT INTO reports.inbox_deduplicacion " +
                                                        "(event_id, id_recepcion, received_at, estado_inbox, lease_token, leased_at, first_received_at) "
                                                        +
                                                        "VALUES (?, 1, now(), 'RESERVADO', ?, now(), now())")) {
                                ps.setObject(1, UUID.randomUUID());
                                ps.setObject(2, UUID.randomUUID());
                                assertThatThrownBy(ps::executeUpdate)
                                                .isInstanceOf(SQLException.class)
                                                .hasMessageContaining("permission denied");
                        }

                        // Intento TRUNCATE directo
                        try (Statement stmt = conn.createStatement()) {
                                assertThatThrownBy(() -> stmt.execute("TRUNCATE TABLE reports.log_auditoria_operacion"))
                                                .isInstanceOf(SQLException.class)
                                                .hasMessageContaining("permission denied");
                        }
                }
        }

        @Test
        @Order(16)
        @DisplayName("16. reports_app no puede ejecutar DDL ni adoptar el rol reports_owner")
        void test16_reportsAppCannotExecuteDdlOrAdoptOwnerRole() throws Exception {
                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), "reports_app", "app_pass");
                                Statement stmt = conn.createStatement()) {

                        // Intento DDL directo
                        assertThatThrownBy(() -> stmt.execute("CREATE TABLE reports.test_unauthorized (id INT)"))
                                        .isInstanceOf(SQLException.class)
                                        .hasMessageContaining("permission denied");

                        // Intento escalar a reports_owner
                        assertThatThrownBy(() -> stmt.execute("SET ROLE reports_owner"))
                                        .isInstanceOf(SQLException.class)
                                        .hasMessageContaining("permission denied");
                }
        }

        @Test
        @Order(17)
        @DisplayName("17. Las secuencias no quedan expuestas con privilegios innecesarios a reports_app")
        void test17_sequencesNotOverPrivileged() throws Exception {
                try (Connection conn = DriverManager.getConnection(
                                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                                PreparedStatement ps = conn.prepareStatement(
                                                "SELECT has_sequence_privilege('reports_app', 'reports.evento_candidato_id_candidato_seq', 'USAGE') as has_priv")) {
                        ResultSet rs = ps.executeQuery();
                        assertThat(rs.next()).isTrue();
                        // reports_app no tiene permisos directos sobre secuencias
                        assertThat(rs.getBoolean("has_priv")).isFalse();
                }
        }

        @Test
        @Order(18)
        @DisplayName("18. Flyway valida y verifica el esquema después de aplicarlo")
        void test18_flywayValidatesSchema() {
                flyway.validate();
        }
}
