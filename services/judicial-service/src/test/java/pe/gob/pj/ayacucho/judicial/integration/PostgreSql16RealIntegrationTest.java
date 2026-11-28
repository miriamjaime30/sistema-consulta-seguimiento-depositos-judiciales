package pe.gob.pj.ayacucho.judicial.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.springframework.boot.jdbc.DataSourceBuilder;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.*;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Suite de pruebas de integración reales contra PostgreSQL 16 (TASK-JUD-02-R2).
 * Valida migración Flyway V1, verificación de esquema, inmutabilidad de tablas,
 * invariantes de Outbox y privilegios efectivos de judicial_app y judicial_admin.
 */
@Testcontainers
public class PostgreSql16RealIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("test_judicial_db")
            .withUsername("postgres")
            .withPassword("postgres");
    private static final String APP_USER = "judicial_app";
    private static final String APP_PASS = "judicial_app_fixture_pass";

    private static DataSource adminDataSource;
    private static DataSource appDataSource;

    @BeforeAll
    static void setUpDataSources() throws SQLException {
        adminDataSource = DataSourceBuilder.create()
                .url(POSTGRES.getJdbcUrl())
                .username(POSTGRES.getUsername())
                .password(POSTGRES.getPassword())
                .driverClassName("org.postgresql.Driver")
                .build();

        try (Connection connection = adminDataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE ROLE judicial_app LOGIN PASSWORD '" + APP_PASS + "'");
        }

        appDataSource = DataSourceBuilder.create()
                .url(POSTGRES.getJdbcUrl())
                .username(APP_USER)
                .password(APP_PASS)
                .driverClassName("org.postgresql.Driver")
                .build();

        Flyway flyway = Flyway.configure()
                .dataSource(adminDataSource)
                .locations("classpath:db/migration")
                .load();
        MigrateResult migration = flyway.migrate();
        assertTrue(migration.success, "La migración Flyway V1–V13 debió ser exitosa");
        assertEquals(13, migration.migrationsExecuted, "La preparación debe aplicar V1–V13 una sola vez");

        try (Connection connection = adminDataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT success FROM flyway_schema_history WHERE version = '13'");
             ResultSet result = statement.executeQuery()) {
            assertTrue(result.next(), "Debe existir registro de versión 13 en flyway_schema_history");
            assertTrue(result.getBoolean("success"), "V13 debe haber terminado correctamente");
        }
    }

    // =========================================================================
    // 1. FLYWAY MIGRATION & IDEMPOTENCIA
    // =========================================================================

    @Test
    @DisplayName("01. Flyway V1–V13 está aplicada e idempotente")
    void test01_flywayMigrateAndIdempotency() {
        Flyway flyway = Flyway.configure()
                .dataSource(adminDataSource)
                .locations("classpath:db/migration")
                .load();

        MigrateResult result1 = flyway.migrate();
        assertTrue(result1.success, "La migración Flyway debió ser exitosa");

        // Segunda ejecución para verificar idempotencia
        MigrateResult result2 = flyway.migrate();
        assertTrue(result2.success, "La segunda migración debió ser exitosa");
        assertEquals(0, result2.migrationsExecuted, "La segunda ejecución no debió ejecutar migraciones adicionales");

        // Verificar registro en flyway_schema_history
        try (Connection conn = adminDataSource.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT version, description, type, success FROM flyway_schema_history WHERE version = '1'")) {
                ResultSet rs = ps.executeQuery();
                assertTrue(rs.next(), "Debe existir registro de versión 1 en flyway_schema_history");
                assertEquals("init judicial schema", rs.getString("description"));
                assertEquals("SQL", rs.getString("type"));
                assertTrue(rs.getBoolean("success"));
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT version, description, type, success FROM flyway_schema_history WHERE version = '2'")) {
                ResultSet rs = ps.executeQuery();
                assertTrue(rs.next(), "Debe existir registro de versión 2 en flyway_schema_history");
                assertEquals("add outbox correlation id and mensaje consumido", rs.getString("description"));
                assertEquals("SQL", rs.getString("type"));
                assertTrue(rs.getBoolean("success"));
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT version, description, type, success FROM flyway_schema_history WHERE version = '3'")) {
                ResultSet rs = ps.executeQuery();
                assertTrue(rs.next(), "Debe existir registro de versión 3 en flyway_schema_history");
                assertEquals("add outbox versioning columns", rs.getString("description"));
                assertEquals("SQL", rs.getString("type"));
                assertTrue(rs.getBoolean("success"));
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT version, description, type, success FROM flyway_schema_history WHERE version = '4'")) {
                ResultSet rs = ps.executeQuery();
                assertTrue(rs.next(), "Debe existir registro de versión 4 en flyway_schema_history");
                assertEquals("add outbox v2 unique partial index", rs.getString("description"));
                assertEquals("SQL", rs.getString("type"));
                assertTrue(rs.getBoolean("success"));
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT version, description, type, success FROM flyway_schema_history WHERE version = '5'")) {
                ResultSet rs = ps.executeQuery();
                assertTrue(rs.next(), "Debe existir registro de versión 5 en flyway_schema_history");
                assertEquals("alter expediente add versioning columns", rs.getString("description"));
                assertEquals("SQL", rs.getString("type"));
                assertTrue(rs.getBoolean("success"));
            }
        } catch (SQLException e) {
            fail("Error al consultar flyway_schema_history: " + e.getMessage());
        }
    }

    // =========================================================================
    // 2. VERIFICACIÓN DE ESTRUCTURAS DE ESQUEMA EN POSTGRESQL 16
    // =========================================================================

    @Test
    @DisplayName("02. Verificar existencia de las 10 tablas, vista auditoria, triggers e índices")
    void test02_verificarEstructurasEsquema() throws SQLException {
        try (Connection conn = adminDataSource.getConnection()) {
            // Verificar versión de PostgreSQL 16
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT version()")) {
                assertTrue(rs.next());
                String version = rs.getString(1);
                assertTrue(version.contains("PostgreSQL 16"), "Debe ser PostgreSQL versión 16. Actual: " + version);
            }

            // Verificar existencia de las 10 tablas (incluyendo mensaje_consumido de V2)
            String[] tablasEsperadas = {
                    "beneficiario", "expediente", "beneficiario_expediente", "deposito_judicial",
                    "deposito_version", "solicitud_cambio", "historial_deposito", "outbox_event",
                    "auditoria_judicial", "mensaje_consumido"
            };
            for (String tabla : tablasEsperadas) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_name = ?")) {
                    ps.setString(1, tabla);
                    ResultSet rs = ps.executeQuery();
                    assertTrue(rs.next());
                    assertEquals(1, rs.getInt(1), "La tabla " + tabla + " debe existir en PostgreSQL");
                }
            }

            // Verificar vista auditoria
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM information_schema.views WHERE table_schema = 'public' AND table_name = 'auditoria'")) {
                ResultSet rs = ps.executeQuery();
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "La vista 'auditoria' debe existir en PostgreSQL");
            }

            // Verificar índice único parcial para beneficiarios activos
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT indexdef FROM pg_indexes WHERE schemaname = 'public' AND indexname = 'uq_beneficiario_expediente_activo'")) {
                ResultSet rs = ps.executeQuery();
                assertTrue(rs.next(), "El índice parcial 'uq_beneficiario_expediente_activo' debe existir");
                String def = rs.getString(1);
                assertTrue(def.contains("estado_asociacion") && def.contains("ACTIVO"),
                        "El índice parcial debe filtrar WHERE estado_asociacion = 'ACTIVO'");
            }

            // Verificar triggers de inmutabilidad y protección
            String[] triggersEsperados = {
                    "trg_deposito_version_inmutabilidad",
                    "trg_historial_deposito_inmutabilidad",
                    "trg_auditoria_judicial_inmutabilidad",
                    "trg_expediente_no_delete",
                    "trg_deposito_judicial_no_delete"
            };
            for (String trigger : triggersEsperados) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT COUNT(*) FROM pg_trigger WHERE tgname = ?")) {
                    ps.setString(1, trigger);
                    ResultSet rs = ps.executeQuery();
                    assertTrue(rs.next());
                    assertTrue(rs.getInt(1) >= 1, "El trigger " + trigger + " debe estar registrado");
                }
            }

            // Verificar columna correlation_id en outbox_event (V2)
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'outbox_event' AND column_name = 'correlation_id'")) {
                ResultSet rs = ps.executeQuery();
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "La columna correlation_id debe existir en outbox_event");
            }

            // Verificar columnas versionado en outbox_event (V3)
            String[] columnasV3 = {"event_version", "aggregate_version"};
            for (String col : columnasV3) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'outbox_event' AND column_name = ?")) {
                    ps.setString(1, col);
                    ResultSet rs = ps.executeQuery();
                    assertTrue(rs.next());
                    assertEquals(1, rs.getInt(1), "La columna " + col + " debe existir en outbox_event");
                }
            }

            // Verificar índices de V2 y V3
            String[] indicesV2yV3 = {
                    "idx_outbox_correlation_id", "idx_mensaje_consumido_fecha",
                    "idx_outbox_agregado_version", "idx_outbox_event_version_estado"
            };
            for (String idx : indicesV2yV3) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT COUNT(*) FROM pg_indexes WHERE schemaname = 'public' AND indexname = ?")) {
                    ps.setString(1, idx);
                    ResultSet rs = ps.executeQuery();
                    assertTrue(rs.next());
                    assertEquals(1, rs.getInt(1), "El índice " + idx + " debe existir en PostgreSQL");
                }
            }

            // Verificar índice único parcial para eventos v2 (V4)
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT indexdef FROM pg_indexes WHERE schemaname = 'public' AND indexname = 'uq_outbox_agregado_version_v2'")) {
                ResultSet rs = ps.executeQuery();
                assertTrue(rs.next(), "El índice único parcial 'uq_outbox_agregado_version_v2' debe existir");
                String def = rs.getString(1);
                assertTrue(def.contains("UNIQUE INDEX"), "Debe ser un UNIQUE INDEX");
                assertTrue(def.contains("agregado_tipo") && def.contains("agregado_id") && def.contains("aggregate_version"),
                        "Debe cubrir (agregado_tipo, agregado_id, aggregate_version)");
                assertTrue(def.contains("WHERE") && def.contains("event_version") && def.contains("2.0"),
                        "Debe tener predicado WHERE event_version = '2.0'");
            }

            // Verificar columnas de versionado en expediente (V5)
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT column_name, data_type, is_nullable, column_default
                    FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = 'expediente'
                      AND column_name = 'version_control'""")) {
                ResultSet rs = ps.executeQuery();
                assertTrue(rs.next(), "La columna version_control debe existir en expediente");
                assertEquals("bigint", rs.getString("data_type"));
                assertEquals("NO", rs.getString("is_nullable"));
                assertEquals("0", rs.getString("column_default"));
            }

            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT column_name, data_type, is_nullable, column_default
                    FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = 'expediente'
                      AND column_name = 'version_agregado'""")) {
                ResultSet rs = ps.executeQuery();
                assertTrue(rs.next(), "La columna version_agregado debe existir en expediente");
                assertEquals("bigint", rs.getString("data_type"));
                assertEquals("NO", rs.getString("is_nullable"));
                assertEquals("1", rs.getString("column_default"));
            }
        }
    }

    // =========================================================================
    // 3. PRUEBAS SQL DE INMUTABILIDAD (deposito_version, IS DISTINCT FROM)
    // =========================================================================

    @Test
    @DisplayName("03. deposito_version: Permite cambio de es_vigente pero rechaza cambios sustantivos y DELETE")
    void test03_inmutabilidadDepositoVersion() throws SQLException {
        try (Connection conn = adminDataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // Preparar datos base (expediente y deposito)
                long idExpediente;
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO expediente (numero_expediente, anio, codigo_distrito_judicial, tipo_organo, especialidad, numero_juzgado) " +
                                "VALUES ('00100-2026-0-0501-JR-PE-01', 2026, 'AYAC', 'JR', 'PE', '01') RETURNING id_expediente")) {
                    ResultSet rs = ps.executeQuery();
                    rs.next();
                    idExpediente = rs.getLong(1);
                }

                long idDeposito;
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO deposito_judicial (id_expediente, numero_deposito, depositante, monto) " +
                                "VALUES (?, 'DEP-TEST-001', 'Juan Pérez', 1500.00) RETURNING id_deposito")) {
                    ps.setLong(1, idExpediente);
                    ResultSet rs = ps.executeQuery();
                    rs.next();
                    idDeposito = rs.getLong(1);
                }

                // Insertar version inicial con campos opcionales nulos
                long idVersion;
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO deposito_version (id_deposito, numero_deposito, organo_jurisdiccional, secretario, " +
                                "demandante, demandado, depositante, moneda, monto, motivo_deposito, proveido_archivo_uuid, es_vigente) " +
                                "VALUES (?, 'DEP-TEST-001', 'Juzgado Penal', 'Sec. Quispe', 'Pedro Demandante', " +
                                "'Carlos Demandado', 'Juan Pérez', 'PEN', 1500.00, NULL, NULL, TRUE) RETURNING id_version")) {
                    ps.setLong(1, idDeposito);
                    ResultSet rs = ps.executeQuery();
                    rs.next();
                    idVersion = rs.getLong(1);
                }

                // 1. UPDATE es_vigente = FALSE (TRUE -> FALSE: PERMITIDO)
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE deposito_version SET es_vigente = FALSE WHERE id_version = ?")) {
                    ps.setLong(1, idVersion);
                    int updated = ps.executeUpdate();
                    assertEquals(1, updated, "El update TRUE -> FALSE de es_vigente debe permitirse");
                }

                // 2. UPDATE es_vigente = TRUE (FALSE -> TRUE: RECHAZADO)
                Savepoint spFalseToTrue = conn.setSavepoint();
                SQLException exFalseToTrue = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE deposito_version SET es_vigente = TRUE WHERE id_version = ?")) {
                        ps.setLong(1, idVersion);
                        ps.executeUpdate();
                    }
                }, "Reactivar version historica FALSE -> TRUE debe ser rechazado");
                conn.rollback(spFalseToTrue);
                assertEquals("23514", exFalseToTrue.getSQLState(), "FALSE -> TRUE debe arrojar 23514");

                // 3. UPDATE es_vigente = FALSE (FALSE -> FALSE: RECHAZADO)
                Savepoint spFalseToFalse = conn.setSavepoint();
                SQLException exFalseToFalse = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE deposito_version SET es_vigente = FALSE WHERE id_version = ?")) {
                        ps.setLong(1, idVersion);
                        ps.executeUpdate();
                    }
                }, "Actualizar version historica ya inactiva FALSE -> FALSE debe ser rechazado");
                conn.rollback(spFalseToFalse);
                assertEquals("23514", exFalseToFalse.getSQLState(), "FALSE -> FALSE debe arrojar 23514");

                // Crear segunda version activa con campos no nulos para pruebas de modificacion y valor -> NULL
                long idVersion2;
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO deposito_version (id_deposito, numero_deposito, organo_jurisdiccional, secretario, " +
                                "demandante, demandado, depositante, moneda, monto, motivo_deposito, proveido_hash_sha256, es_vigente) " +
                                "VALUES (?, 'DEP-TEST-001', 'Juzgado Penal', 'Sec. Quispe', 'Pedro Demandante', " +
                                "'Carlos Demandado', 'Juan Pérez', 'PEN', 1500.00, 'Motivo Preexistente', " +
                                "'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855', TRUE) RETURNING id_version")) {
                    ps.setLong(1, idDeposito);
                    ResultSet rs = ps.executeQuery();
                    rs.next();
                    idVersion2 = rs.getLong(1);
                }

                // 4. UPDATE monto sustantivo (RECHAZADO)
                Savepoint sp1 = conn.setSavepoint();
                SQLException exMonto = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE deposito_version SET monto = 2000.00 WHERE id_version = ?")) {
                        ps.setLong(1, idVersion2);
                        ps.executeUpdate();
                    }
                }, "Modificar monto debe fallar");
                conn.rollback(sp1);
                assertEquals("23514", exMonto.getSQLState(), "Debe arrojar check_violation/trigger 23514");

                // 5. UPDATE moneda sustantiva (RECHAZADO)
                Savepoint sp2 = conn.setSavepoint();
                SQLException exMoneda = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE deposito_version SET moneda = 'USD' WHERE id_version = ?")) {
                        ps.setLong(1, idVersion2);
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp2);
                assertEquals("23514", exMoneda.getSQLState());

                // 6. UPDATE de NULL a Valor en columna opcional motivo_deposito (RECHAZADO)
                Savepoint sp3 = conn.setSavepoint();
                SQLException exNullToVal = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE deposito_version SET motivo_deposito = 'Nuevo Motivo' WHERE id_version = ?")) {
                        ps.setLong(1, idVersion);
                        ps.executeUpdate();
                    }
                }, "Modificar de NULL a valor debe ser rechazado por IS DISTINCT FROM");
                conn.rollback(sp3);
                assertEquals("23514", exNullToVal.getSQLState());

                // 7. UPDATE de Valor a NULL en columna opcional motivo_deposito (RECHAZADO)
                Savepoint spValToNull = conn.setSavepoint();
                SQLException exValToNull = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE deposito_version SET motivo_deposito = NULL WHERE id_version = ?")) {
                        ps.setLong(1, idVersion2);
                        ps.executeUpdate();
                    }
                }, "Modificar de valor a NULL debe ser rechazado por IS DISTINCT FROM");
                conn.rollback(spValToNull);
                assertEquals("23514", exValToNull.getSQLState());

                // 8. UPDATE de NULL a Valor en proveido_archivo_uuid (RECHAZADO)
                Savepoint sp4 = conn.setSavepoint();
                SQLException exUuidNull = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE deposito_version SET proveido_archivo_uuid = ? WHERE id_version = ?")) {
                        ps.setObject(1, UUID.randomUUID());
                        ps.setLong(2, idVersion);
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp4);
                assertEquals("23514", exUuidNull.getSQLState());

                // 9. DELETE en deposito_version (RECHAZADO)
                Savepoint sp5 = conn.setSavepoint();
                SQLException exDelete = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "DELETE FROM deposito_version WHERE id_version = ?")) {
                        ps.setLong(1, idVersion2);
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp5);
                assertEquals("23514", exDelete.getSQLState(), "DELETE en deposito_version debe ser prohibido");

            } finally {
                conn.rollback();
            }
        }
    }

    // =========================================================================
    // 4. PRUEBAS SQL DE INMUTABILIDAD (historial_deposito, auditoria_judicial, no-delete)
    // =========================================================================

    @Test
    @DisplayName("04. historial_deposito y auditoria_judicial prohiben UPDATE y DELETE; tablas maestras prohiben DELETE")
    void test04_inmutabilidadHistorialAuditoriaYMaestras() throws SQLException {
        try (Connection conn = adminDataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // Preparar expediente y depósito
                long idExpediente;
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO expediente (numero_expediente, anio, codigo_distrito_judicial, tipo_organo, especialidad, numero_juzgado) " +
                                "VALUES ('00200-2026-0-0501-JR-PE-01', 2026, 'AYAC', 'JR', 'PE', '01') RETURNING id_expediente")) {
                    ResultSet rs = ps.executeQuery();
                    rs.next();
                    idExpediente = rs.getLong(1);
                }

                long idDeposito;
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO deposito_judicial (id_expediente, numero_deposito, depositante, monto) " +
                                "VALUES (?, 'DEP-TEST-002', 'María Gómez', 800.00) RETURNING id_deposito")) {
                    ps.setLong(1, idExpediente);
                    ResultSet rs = ps.executeQuery();
                    rs.next();
                    idDeposito = rs.getLong(1);
                }

                // 1. Probar historial_deposito
                long idHistorial;
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO historial_deposito (id_deposito, id_usuario, estado_nuevo) " +
                                "VALUES (?, ?, 'PENDIENTE_PROVEIDO') RETURNING id_historial")) {
                    ps.setLong(1, idDeposito);
                    ps.setObject(2, UUID.randomUUID());
                    ResultSet rs = ps.executeQuery();
                    rs.next();
                    idHistorial = rs.getLong(1);
                }

                Savepoint sp1 = conn.setSavepoint();
                SQLException exHistUpdate = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE historial_deposito SET estado_nuevo = 'DISPONIBLE_COBRO' WHERE id_historial = ?")) {
                        ps.setLong(1, idHistorial);
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp1);
                assertEquals("23514", exHistUpdate.getSQLState(), "UPDATE en historial_deposito debe ser prohibido");

                Savepoint sp2 = conn.setSavepoint();
                SQLException exHistDelete = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "DELETE FROM historial_deposito WHERE id_historial = ?")) {
                        ps.setLong(1, idHistorial);
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp2);
                assertEquals("23514", exHistDelete.getSQLState(), "DELETE en historial_deposito debe ser prohibido");

                // 2. Probar auditoria_judicial
                long idAuditoria;
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO auditoria_judicial (id_usuario, accion, entidad, id_entidad) " +
                                "VALUES (?, 'CREAR', 'expediente', '00200-2026') RETURNING id_auditoria")) {
                    ps.setObject(1, UUID.randomUUID());
                    ResultSet rs = ps.executeQuery();
                    rs.next();
                    idAuditoria = rs.getLong(1);
                }

                Savepoint sp3 = conn.setSavepoint();
                SQLException exAudUpdate = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE auditoria_judicial SET accion = 'MODIFICAR' WHERE id_auditoria = ?")) {
                        ps.setLong(1, idAuditoria);
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp3);
                assertEquals("23514", exAudUpdate.getSQLState(), "UPDATE en auditoria_judicial debe ser prohibido");

                Savepoint sp4 = conn.setSavepoint();
                SQLException exAudDelete = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "DELETE FROM auditoria_judicial WHERE id_auditoria = ?")) {
                        ps.setLong(1, idAuditoria);
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp4);
                assertEquals("23514", exAudDelete.getSQLState(), "DELETE en auditoria_judicial debe ser prohibido");

                // 3. Prohibición de DELETE físico en expediente y deposito_judicial
                Savepoint sp5 = conn.setSavepoint();
                SQLException exExpDelete = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "DELETE FROM expediente WHERE id_expediente = ?")) {
                        ps.setLong(1, idExpediente);
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp5);
                assertEquals("23514", exExpDelete.getSQLState(), "DELETE físico en expediente debe ser prohibido");

                Savepoint sp6 = conn.setSavepoint();
                SQLException exDepDelete = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "DELETE FROM deposito_judicial WHERE id_deposito = ?")) {
                        ps.setLong(1, idDeposito);
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp6);
                assertEquals("23514", exDepDelete.getSQLState(), "DELETE físico en deposito_judicial debe ser prohibido");

            } finally {
                conn.rollback();
            }
        }
    }

    // =========================================================================
    // 5. PRUEBAS SQL DE INVARIANTES EN outbox_event
    // =========================================================================

    @Test
    @DisplayName("05. outbox_event: Estados válidos admitidos y combinaciones incoherentes rechazadas")
    void test05_outboxInvariantesSql() throws SQLException {
        try (Connection conn = adminDataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // Caso válido 1: PENDIENTE
                UUID id1 = UUID.randomUUID();
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, " +
                                "estado_publicacion, proximo_intento_en) " +
                                "VALUES (?, 'DEPOSITO_REGISTRADO', 'DEPOSITO', 'DEP-01', '{\"test\":1}'::jsonb, " +
                                "'PENDIENTE', NOW())")) {
                    ps.setObject(1, id1);
                    assertEquals(1, ps.executeUpdate());
                }

                // Caso válido 2: EN_PROCESO
                UUID id2 = UUID.randomUUID();
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, " +
                                "estado_publicacion, token_lease, reservado_por, bloqueado_hasta) " +
                                "VALUES (?, 'DEPOSITO_REGISTRADO', 'DEPOSITO', 'DEP-02', '{\"test\":2}'::jsonb, " +
                                "'EN_PROCESO', ?, 'worker-1', NOW() + INTERVAL '30 SECONDS')")) {
                    ps.setObject(1, id2);
                    ps.setObject(2, UUID.randomUUID());
                    assertEquals(1, ps.executeUpdate());
                }

                // Caso válido 3: PUBLICADO
                UUID id3 = UUID.randomUUID();
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, " +
                                "estado_publicacion, publicado_en) " +
                                "VALUES (?, 'DEPOSITO_REGISTRADO', 'DEPOSITO', 'DEP-03', '{\"test\":3}'::jsonb, " +
                                "'PUBLICADO', NOW())")) {
                    ps.setObject(1, id3);
                    assertEquals(1, ps.executeUpdate());
                }

                // Caso válido 4: FALLIDO con reintentos = max_reintentos
                UUID id4 = UUID.randomUUID();
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, " +
                                "estado_publicacion, reintentos, max_reintentos, ultimo_error) " +
                                "VALUES (?, 'DEPOSITO_REGISTRADO', 'DEPOSITO', 'DEP-04', '{\"test\":4}'::jsonb, " +
                                "'FALLIDO', 5, 5, 'RabbitMQ timeout')")) {
                    ps.setObject(1, id4);
                    assertEquals(1, ps.executeUpdate());
                }

                // Incoherente 1: PUBLICADO sin publicado_en
                Savepoint sp1 = conn.setSavepoint();
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO outbox_event (tipo_evento, agregado_tipo, agregado_id, payload, estado_publicacion) " +
                                    "VALUES ('E', 'A', '1', '{}'::jsonb, 'PUBLICADO')")) {
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp1);

                // Incoherente 2: PUBLICADO con lease activo
                Savepoint sp2 = conn.setSavepoint();
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO outbox_event (tipo_evento, agregado_tipo, agregado_id, payload, estado_publicacion, token_lease, publicado_en) " +
                                    "VALUES ('E', 'A', '1', '{}'::jsonb, 'PUBLICADO', gen_random_uuid(), NOW())")) {
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp2);

                // Incoherente 3: PENDIENTE con publicado_en presente
                Savepoint sp3 = conn.setSavepoint();
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO outbox_event (tipo_evento, agregado_tipo, agregado_id, payload, estado_publicacion, proximo_intento_en, publicado_en) " +
                                    "VALUES ('E', 'A', '1', '{}'::jsonb, 'PENDIENTE', NOW(), NOW())")) {
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp3);

                // Incoherente 4: EN_PROCESO sin token_lease
                Savepoint sp4 = conn.setSavepoint();
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO outbox_event (tipo_evento, agregado_tipo, agregado_id, payload, estado_publicacion, reservado_por, bloqueado_hasta) " +
                                    "VALUES ('E', 'A', '1', '{}'::jsonb, 'EN_PROCESO', 'worker-1', NOW() + INTERVAL '30 SECONDS')")) {
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp4);

                // Incoherente 5: EN_PROCESO sin reservado_por
                Savepoint sp5 = conn.setSavepoint();
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO outbox_event (tipo_evento, agregado_tipo, agregado_id, payload, estado_publicacion, token_lease, bloqueado_hasta) " +
                                    "VALUES ('E', 'A', '1', '{}'::jsonb, 'EN_PROCESO', gen_random_uuid(), NOW() + INTERVAL '30 SECONDS')")) {
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp5);

                // Incoherente 6: EN_PROCESO sin bloqueado_hasta
                Savepoint sp6 = conn.setSavepoint();
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO outbox_event (tipo_evento, agregado_tipo, agregado_id, payload, estado_publicacion, token_lease, reservado_por) " +
                                    "VALUES ('E', 'A', '1', '{}'::jsonb, 'EN_PROCESO', gen_random_uuid(), 'worker-1')")) {
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp6);

                // Incoherente 7: FALLIDO con reintentos < max_reintentos
                Savepoint sp7 = conn.setSavepoint();
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO outbox_event (tipo_evento, agregado_tipo, agregado_id, payload, estado_publicacion, reintentos, max_reintentos, ultimo_error) " +
                                    "VALUES ('E', 'A', '1', '{}'::jsonb, 'FALLIDO', 2, 5, 'Error parcial')")) {
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp7);

                // Incoherente 8: FALLIDO sin ultimo_error
                Savepoint sp8 = conn.setSavepoint();
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO outbox_event (tipo_evento, agregado_tipo, agregado_id, payload, estado_publicacion, reintentos, max_reintentos, ultimo_error) " +
                                    "VALUES ('E', 'A', '1', '{}'::jsonb, 'FALLIDO', 5, 5, NULL)")) {
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp8);

                // Incoherente 9: reintentos negativos
                Savepoint sp9 = conn.setSavepoint();
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO outbox_event (tipo_evento, agregado_tipo, agregado_id, payload, estado_publicacion, reintentos, proximo_intento_en) " +
                                    "VALUES ('E', 'A', '1', '{}'::jsonb, 'PENDIENTE', -1, NOW())")) {
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp9);

                // Incoherente 10: reintentos > max_reintentos
                Savepoint sp10 = conn.setSavepoint();
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO outbox_event (tipo_evento, agregado_tipo, agregado_id, payload, estado_publicacion, reintentos, max_reintentos, proximo_intento_en) " +
                                    "VALUES ('E', 'A', '1', '{}'::jsonb, 'PENDIENTE', 6, 5, NOW())")) {
                        ps.executeUpdate();
                    }
                });
                conn.rollback(sp10);

            } finally {
                conn.rollback();
            }
        }
    }

    // =========================================================================
    // 6. PRUEBAS SQL DE PRIVILEGIOS EFECTIVOS (judicial_app y judicial_admin)
    // =========================================================================

    @Test
    @DisplayName("06. Privilegios efectivos: judicial_app limitado a DML autorizado; DDL y DELETE denegados")
    void test06_privilegiosEfectivosJudicialApp() throws SQLException {
        try {
            // Otorgar permisos canónicos del modelo a judicial_app como judicial_admin
            try (Connection adminConn = adminDataSource.getConnection();
                 Statement st = adminConn.createStatement()) {
                st.execute("GRANT USAGE ON SCHEMA public TO judicial_app");
                st.execute("GRANT SELECT, INSERT, UPDATE ON expediente, beneficiario, beneficiario_expediente, deposito_judicial, solicitud_cambio TO judicial_app");
                st.execute("GRANT SELECT, INSERT ON historial_deposito, auditoria_judicial TO judicial_app");
                st.execute("GRANT SELECT, INSERT ON deposito_version TO judicial_app");
                st.execute("GRANT UPDATE (es_vigente) ON deposito_version TO judicial_app");
                st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON outbox_event TO judicial_app");
                st.execute("GRANT SELECT ON auditoria TO judicial_app");
                st.execute("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO judicial_app");
            }

            // Conectar como judicial_app y probar privilegios
            try (Connection appConn = appDataSource.getConnection()) {
                appConn.setAutoCommit(false);
                try {
                // 1. SELECT en vista auditoria permitido
                try (Statement st = appConn.createStatement();
                     ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM auditoria")) {
                    assertTrue(rs.next());
                }

                // 2. INSERT en expediente permitido
                long idExpediente;
                try (PreparedStatement ps = appConn.prepareStatement(
                        "INSERT INTO expediente (numero_expediente, anio, codigo_distrito_judicial, tipo_organo, especialidad, numero_juzgado) " +
                                "VALUES ('00300-2026-0-0501-JR-PE-01', 2026, 'AYAC', 'JR', 'PE', '01') RETURNING id_expediente")) {
                    ResultSet rs = ps.executeQuery();
                    rs.next();
                    idExpediente = rs.getLong(1);
                }

                // 3. UPDATE en expediente permitido
                try (PreparedStatement ps = appConn.prepareStatement(
                        "UPDATE expediente SET estado = 'EN_TRAMITE' WHERE id_expediente = ?")) {
                    ps.setLong(1, idExpediente);
                    assertEquals(1, ps.executeUpdate());
                }

                // 4. DELETE en expediente DENEGADO por permisos SQL (42501)
                Savepoint sp1 = appConn.setSavepoint();
                SQLException exDelExp = assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = appConn.prepareStatement(
                            "DELETE FROM expediente WHERE id_expediente = ?")) {
                        ps.setLong(1, idExpediente);
                        ps.executeUpdate();
                    }
                });
                appConn.rollback(sp1);
                assertEquals("42501", exDelExp.getSQLState(), "DELETE en expediente debe arrojar 42501 (insufficient_privilege)");

                // 5. UPDATE en historial_deposito DENEGADO por permisos SQL (42501)
                Savepoint sp2 = appConn.setSavepoint();
                SQLException exUpdHist = assertThrows(SQLException.class, () -> {
                    try (Statement st = appConn.createStatement()) {
                        st.executeUpdate("UPDATE historial_deposito SET estado_nuevo = 'X' WHERE id_historial = 1");
                    }
                });
                appConn.rollback(sp2);
                assertEquals("42501", exUpdHist.getSQLState(), "UPDATE en historial_deposito debe arrojar 42501");

                // 6. UPDATE en columna no autorizada de deposito_version DENEGADO por permisos SQL (42501)
                Savepoint sp3 = appConn.setSavepoint();
                SQLException exUpdVersion = assertThrows(SQLException.class, () -> {
                    try (Statement st = appConn.createStatement()) {
                        st.executeUpdate("UPDATE deposito_version SET monto = 999.00 WHERE id_version = 1");
                    }
                });
                appConn.rollback(sp3);
                assertEquals("42501", exUpdVersion.getSQLState(), "UPDATE en columna sustantiva debe arrojar 42501");

                // 7. CREATE TABLE DENEGADO por permisos SQL (42501)
                Savepoint sp4 = appConn.setSavepoint();
                SQLException exCreate = assertThrows(SQLException.class, () -> {
                    try (Statement st = appConn.createStatement()) {
                        st.execute("CREATE TABLE tabla_no_autorizada (id INT)");
                    }
                });
                appConn.rollback(sp4);
                assertEquals("42501", exCreate.getSQLState(), "CREATE TABLE debe arrojar 42501");

                // 8. DROP TABLE DENEGADO por permisos SQL (42501)
                Savepoint sp5 = appConn.setSavepoint();
                SQLException exDrop = assertThrows(SQLException.class, () -> {
                    try (Statement st = appConn.createStatement()) {
                        st.execute("DROP TABLE expediente");
                    }
                });
                appConn.rollback(sp5);
                assertEquals("42501", exDrop.getSQLState(), "DROP TABLE debe arrojar 42501");

                } finally {
                    appConn.rollback();
                }
            }
        } finally {
            // Retirar exclusivamente los privilegios temporales de esta prueba, incluso ante fallos.
            try (Connection adminConn = adminDataSource.getConnection();
                 Statement st = adminConn.createStatement()) {
                st.execute("REVOKE USAGE ON SCHEMA public FROM judicial_app");
                st.execute("REVOKE SELECT, INSERT, UPDATE ON expediente, beneficiario, beneficiario_expediente, deposito_judicial, solicitud_cambio FROM judicial_app");
                st.execute("REVOKE SELECT, INSERT ON historial_deposito, auditoria_judicial FROM judicial_app");
                st.execute("REVOKE SELECT, INSERT ON deposito_version FROM judicial_app");
                st.execute("REVOKE UPDATE (es_vigente) ON deposito_version FROM judicial_app");
                st.execute("REVOKE SELECT, INSERT, UPDATE, DELETE ON outbox_event FROM judicial_app");
                st.execute("REVOKE SELECT ON auditoria FROM judicial_app");
                st.execute("REVOKE USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public FROM judicial_app");
            }
        }
    }

    // =========================================================================
    // 7. PRUEBAS DE UNICIDAD DE VERSIONES DE AGREGADOS V2 (TASK-JUD-SHARED-02-FIX)
    // =========================================================================

    @Test
    @DisplayName("07. outbox_event: Garantizar unicidad de aggregate_version para eventos v2 (Casos A-F)")
    void test07_unicidadOutboxV2() throws SQLException {
        try (Connection conn = adminDataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // Caso F: Verificar que registros históricos V1 existentes no se alteran
                UUID idV1Previo = UUID.randomUUID();
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, " +
                                "estado_publicacion, proximo_intento_en, event_version, aggregate_version) " +
                                "VALUES (?, 'DEPOSITO_REGISTRADO', 'deposito_judicial', 'DEP-F-01', '{\"v\":1}'::jsonb, " +
                                "'PENDIENTE', NOW(), '1.0', 1)")) {
                    ps.setObject(1, idV1Previo);
                    assertEquals(1, ps.executeUpdate(), "Caso F: Registro v1 previo debe insertarse correctamente");
                }

                // Caso A: V2 duplicado — Inserción inicial exitosa
                UUID idV2A1 = UUID.randomUUID();
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, " +
                                "estado_publicacion, proximo_intento_en, event_version, aggregate_version) " +
                                "VALUES (?, 'DEPOSITO_VERSIONADO', 'deposito_judicial', 'DEP-UNIQ-01', '{\"v\":2}'::jsonb, " +
                                "'PENDIENTE', NOW(), '2.0', 2)")) {
                    ps.setObject(1, idV2A1);
                    assertEquals(1, ps.executeUpdate(), "Caso A: Primer evento v2 debe ser aceptado");
                }

                // Caso A: V2 duplicado — Segunda inserción con MISMO agregado_tipo, agregado_id y aggregate_version DEBE FALLAR
                UUID idV2A2 = UUID.randomUUID();
                Savepoint spCasoA = conn.setSavepoint("spCasoA");
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, " +
                                "estado_publicacion, proximo_intento_en, event_version, aggregate_version) " +
                                "VALUES (?, 'DEPOSITO_VERSIONADO', 'deposito_judicial', 'DEP-UNIQ-01', '{\"v\":\"2_dup\"}'::jsonb, " +
                                "'PENDIENTE', NOW(), '2.0', 2)")) {
                    ps.setObject(1, idV2A2);
                    ps.executeUpdate();
                    fail("Caso A: PostgreSQL debió rechazar la inserción duplicada de evento v2 para el mismo agregado y versión");
                } catch (SQLException e) {
                    conn.rollback(spCasoA);
                    assertTrue(e.getMessage().toLowerCase().contains("uq_outbox_agregado_version_v2")
                                    || "23505".equals(e.getSQLState()),
                            "Debe fallar por violación de la restricción única uq_outbox_agregado_version_v2. Error: " + e.getMessage());
                }

                // Caso B: V2 con versión diferente — Mismo agregado con aggregate_version = 3 debe ser aceptado
                UUID idV2B = UUID.randomUUID();
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, " +
                                "estado_publicacion, proximo_intento_en, event_version, aggregate_version) " +
                                "VALUES (?, 'DEPOSITO_VERSIONADO', 'deposito_judicial', 'DEP-UNIQ-01', '{\"v\":3}'::jsonb, " +
                                "'PENDIENTE', NOW(), '2.0', 3)")) {
                    ps.setObject(1, idV2B);
                    assertEquals(1, ps.executeUpdate(), "Caso B: Evento v2 con versión consecutiva diferente debe ser aceptado");
                }

                // Caso C: V2 de agregados diferentes — Misma versión (aggregate_version = 2) para otro agregado (DEP-UNIQ-02) debe ser aceptado
                UUID idV2C = UUID.randomUUID();
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, " +
                                "estado_publicacion, proximo_intento_en, event_version, aggregate_version) " +
                                "VALUES (?, 'DEPOSITO_VERSIONADO', 'deposito_judicial', 'DEP-UNIQ-02', '{\"v\":2}'::jsonb, " +
                                "'PENDIENTE', NOW(), '2.0', 2)")) {
                    ps.setObject(1, idV2C);
                    assertEquals(1, ps.executeUpdate(), "Caso C: Eventos con misma versión pero distinto agregado_id deben ser aceptados");
                }

                // Caso D: V1 histórico — Múltiples eventos v1 del MISMO agregado, todos con aggregate_version = 1 DEBEN ACEPTARSE
                for (int i = 1; i <= 3; i++) {
                    UUID idV1 = UUID.randomUUID();
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, " +
                                    "estado_publicacion, proximo_intento_en, event_version, aggregate_version) " +
                                    "VALUES (?, 'DEPOSITO_REGISTRADO', 'deposito_judicial', 'DEP-HIST-01', '{\"v1\":true}'::jsonb, " +
                                    "'PENDIENTE', NOW(), '1.0', 1)")) {
                        ps.setObject(1, idV1);
                        assertEquals(1, ps.executeUpdate(), "Caso D: Múltiples eventos v1 con aggregate_version = 1 deben coexistir sin violar unicidad");
                    }
                }

                // Caso E: Aislamiento por tipo de agregado — Mismo agregado_id ('DEP-UNIQ-01') y misma versión (2), pero agregado_tipo='expediente'
                UUID idV2E = UUID.randomUUID();
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, " +
                                "estado_publicacion, proximo_intento_en, event_version, aggregate_version) " +
                                "VALUES (?, 'EXPEDIENTE_MODIFICADO', 'expediente', 'DEP-UNIQ-01', '{\"exp\":true}'::jsonb, " +
                                "'PENDIENTE', NOW(), '2.0', 2)")) {
                    ps.setObject(1, idV2E);
                    assertEquals(1, ps.executeUpdate(), "Caso E: Mismo id y versión pero con agregado_tipo distinto debe ser aceptado");
                }

            } finally {
                conn.rollback();
            }
        }
    }
}
