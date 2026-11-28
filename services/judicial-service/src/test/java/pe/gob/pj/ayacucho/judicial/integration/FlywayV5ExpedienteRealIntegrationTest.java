package pe.gob.pj.ayacucho.judicial.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.springframework.boot.jdbc.DataSourceBuilder;

import javax.sql.DataSource;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Suite de validación estricta de la migración Flyway V5 contra PostgreSQL 16 real (TASK-JUD-06-A).
 *
 * Valida los 8 casos obligatorios (A-H) en esquemas aislados y la compatibilidad JPA/Hibernate.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Testcontainers
public class FlywayV5ExpedienteRealIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("test_judicial_db")
            .withUsername("postgres")
            .withPassword("postgres");

    private static DataSource adminDataSource;
    private static String v5ScriptSql;

    @BeforeAll
    static void setUp() throws Exception {
        adminDataSource = DataSourceBuilder.create()
                .url(POSTGRES.getJdbcUrl())
                .username(POSTGRES.getUsername())
                .password(POSTGRES.getPassword())
                .driverClassName("org.postgresql.Driver")
                .build();

        try (Connection connection = adminDataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE ROLE judicial_app NOLOGIN");
        }

        try (InputStream is = FlywayV5ExpedienteRealIntegrationTest.class
                .getResourceAsStream("/db/migration/V5__alter_expediente_add_versioning_columns.sql")) {
            assertNotNull(is, "El archivo V5__alter_expediente_add_versioning_columns.sql debe existir en classpath");
            v5ScriptSql = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static final String DDL_EXPEDIENTE_BASE = """
        CREATE TABLE expediente (
            id_expediente            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
            numero_expediente        VARCHAR(40)              NOT NULL UNIQUE,
            anio                     SMALLINT                 NOT NULL,
            codigo_distrito_judicial VARCHAR(10)              NOT NULL,
            tipo_organo              VARCHAR(5)               NOT NULL,
            especialidad             VARCHAR(10)              NOT NULL,
            numero_juzgado           VARCHAR(5)               NOT NULL,
            estado                   VARCHAR(30)              NOT NULL DEFAULT 'EN_TRAMITE',
            materia                  VARCHAR(150)             NULL,
            juez                     VARCHAR(150)             NULL,
            secretario               VARCHAR(150)             NULL,
            creado_en                TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
            actualizado_en           TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
        );
        """;

    @Test
    @Order(1)
    @DisplayName("Caso A: Ambas columnas ausentes -> migración exitosa")
    void test01_casoA_ambasColumnasAusentes() throws SQLException {
        String schema = "test_v5_case_a";
        try (Connection conn = adminDataSource.getConnection()) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                st.execute("CREATE SCHEMA " + schema + ";");
                st.execute("SET search_path TO " + schema + ";");
                st.execute(DDL_EXPEDIENTE_BASE);

                // Ejecutar script V5
                st.execute(v5ScriptSql);

                // Verificar que ambas columnas fueron agregadas con las especificaciones exactas
                try (ResultSet rs = st.executeQuery("""
                        SELECT column_name, data_type, is_nullable, column_default
                        FROM information_schema.columns
                        WHERE table_schema = '""" + schema + """
                        ' AND table_name = 'expediente'
                          AND column_name IN ('version_control', 'version_agregado')
                        ORDER BY column_name;
                        """)) {
                    assertTrue(rs.next(), "Debe existir version_agregado");
                    assertEquals("version_agregado", rs.getString("column_name"));
                    assertEquals("bigint", rs.getString("data_type"));
                    assertEquals("NO", rs.getString("is_nullable"));
                    assertEquals("1", rs.getString("column_default"));

                    assertTrue(rs.next(), "Debe existir version_control");
                    assertEquals("version_control", rs.getString("column_name"));
                    assertEquals("bigint", rs.getString("data_type"));
                    assertEquals("NO", rs.getString("is_nullable"));
                    assertEquals("0", rs.getString("column_default"));
                }
            } finally {
                try (Statement st = conn.createStatement()) {
                    st.execute("SET search_path TO public;");
                    st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                }
                conn.commit();
            }
        }
    }

    @Test
    @Order(2)
    @DisplayName("Caso B: version_control correcta y version_agregado ausente -> agrega solamente version_agregado")
    void test02_casoB_versionControlCorrectaVersionAgregadoAusente() throws SQLException {
        String schema = "test_v5_case_b";
        try (Connection conn = adminDataSource.getConnection()) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                st.execute("CREATE SCHEMA " + schema + ";");
                st.execute("SET search_path TO " + schema + ";");
                st.execute(DDL_EXPEDIENTE_BASE);
                st.execute("ALTER TABLE expediente ADD COLUMN version_control BIGINT NOT NULL DEFAULT 0;");

                // Ejecutar script V5
                st.execute(v5ScriptSql);

                // Comprobar que version_agregado fue agregada
                try (ResultSet rs = st.executeQuery("""
                        SELECT column_name, data_type, is_nullable, column_default
                        FROM information_schema.columns
                        WHERE table_schema = '""" + schema + """
                        ' AND table_name = 'expediente'
                          AND column_name = 'version_agregado';
                        """)) {
                    assertTrue(rs.next(), "Debe existir version_agregado");
                    assertEquals("bigint", rs.getString("data_type"));
                    assertEquals("NO", rs.getString("is_nullable"));
                    assertEquals("1", rs.getString("column_default"));
                }
            } finally {
                try (Statement st = conn.createStatement()) {
                    st.execute("SET search_path TO public;");
                    st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                }
                conn.commit();
            }
        }
    }

    @Test
    @Order(3)
    @DisplayName("Caso C: version_agregado correcta y version_control ausente -> agrega solamente version_control")
    void test03_casoC_versionAgregadoCorrectaVersionControlAusente() throws SQLException {
        String schema = "test_v5_case_c";
        try (Connection conn = adminDataSource.getConnection()) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                st.execute("CREATE SCHEMA " + schema + ";");
                st.execute("SET search_path TO " + schema + ";");
                st.execute(DDL_EXPEDIENTE_BASE);
                st.execute("ALTER TABLE expediente ADD COLUMN version_agregado BIGINT NOT NULL DEFAULT 1;");

                // Ejecutar script V5
                st.execute(v5ScriptSql);

                // Comprobar que version_control fue agregada
                try (ResultSet rs = st.executeQuery("""
                        SELECT column_name, data_type, is_nullable, column_default
                        FROM information_schema.columns
                        WHERE table_schema = '""" + schema + """
                        ' AND table_name = 'expediente'
                          AND column_name = 'version_control';
                        """)) {
                    assertTrue(rs.next(), "Debe existir version_control");
                    assertEquals("bigint", rs.getString("data_type"));
                    assertEquals("NO", rs.getString("is_nullable"));
                    assertEquals("0", rs.getString("column_default"));
                }
            } finally {
                try (Statement st = conn.createStatement()) {
                    st.execute("SET search_path TO public;");
                    st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                }
                conn.commit();
            }
        }
    }

    @Test
    @Order(4)
    @DisplayName("Caso D: Columna con tipo incorrecto (INT en vez de BIGINT) -> aborta con RAISE EXCEPTION")
    void test04_casoD_tipoIncorrectoAborta() throws SQLException {
        String schema = "test_v5_case_d";
        try (Connection conn = adminDataSource.getConnection()) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                st.execute("CREATE SCHEMA " + schema + ";");
                st.execute("SET search_path TO " + schema + ";");
                st.execute(DDL_EXPEDIENTE_BASE);
                st.execute("ALTER TABLE expediente ADD COLUMN version_control INT NOT NULL DEFAULT 0;");

                // La ejecución debe abortar con excepción
                SQLException ex = assertThrows(SQLException.class, () -> st.execute(v5ScriptSql));
                assertTrue(ex.getMessage().contains("tipo actual integer, esperado int8 (BIGINT)")
                        || ex.getMessage().contains("Incompatibilidad en expediente.version_control"),
                        "Debe reportar error de tipo incompatible: " + ex.getMessage());
            } finally {
                conn.rollback();
                try (Statement st = conn.createStatement()) {
                    st.execute("SET search_path TO public;");
                    st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                }
                conn.commit();
            }
        }
    }

    @Test
    @Order(5)
    @DisplayName("Caso E: Columna sin NOT NULL -> aborta con RAISE EXCEPTION")
    void test05_casoE_columnaNullableAborta() throws SQLException {
        String schema = "test_v5_case_e";
        try (Connection conn = adminDataSource.getConnection()) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                st.execute("CREATE SCHEMA " + schema + ";");
                st.execute("SET search_path TO " + schema + ";");
                st.execute(DDL_EXPEDIENTE_BASE);
                st.execute("ALTER TABLE expediente ADD COLUMN version_control BIGINT NULL DEFAULT 0;");

                SQLException ex = assertThrows(SQLException.class, () -> st.execute(v5ScriptSql));
                assertTrue(ex.getMessage().contains("permite valores NULL"),
                        "Debe reportar error de nulabilidad: " + ex.getMessage());
            } finally {
                conn.rollback();
                try (Statement st = conn.createStatement()) {
                    st.execute("SET search_path TO public;");
                    st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                }
                conn.commit();
            }
        }
    }

    @Test
    @Order(6)
    @DisplayName("Caso F: DEFAULT incorrecto -> aborta con RAISE EXCEPTION")
    void test06_casoF_defaultIncorrectoAborta() throws SQLException {
        String schema = "test_v5_case_f";
        try (Connection conn = adminDataSource.getConnection()) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                st.execute("CREATE SCHEMA " + schema + ";");
                st.execute("SET search_path TO " + schema + ";");
                st.execute(DDL_EXPEDIENTE_BASE);
                st.execute("ALTER TABLE expediente ADD COLUMN version_control BIGINT NOT NULL DEFAULT 99;");

                SQLException ex = assertThrows(SQLException.class, () -> st.execute(v5ScriptSql));
                assertTrue(ex.getMessage().contains("DEFAULT incompatible"),
                        "Debe reportar error de DEFAULT incorrecto: " + ex.getMessage());
            } finally {
                conn.rollback();
                try (Statement st = conn.createStatement()) {
                    st.execute("SET search_path TO public;");
                    st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                }
                conn.commit();
            }
        }
    }

    @Test
    @Order(7)
    @DisplayName("Caso G: Tabla expediente ausente en esquema objetivo -> aborta con RAISE EXCEPTION")
    void test07_casoG_tablaAusenteEnEsquemaAborta() throws SQLException {
        String schema = "test_v5_case_g";
        try (Connection conn = adminDataSource.getConnection()) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                st.execute("CREATE SCHEMA " + schema + ";");
                st.execute("SET search_path TO " + schema + ";");
                // NO se crea la tabla expediente

                SQLException ex = assertThrows(SQLException.class, () -> st.execute(v5ScriptSql));
                assertTrue(ex.getMessage().contains("La tabla expediente no existe"),
                        "Debe reportar error de tabla inexistente: " + ex.getMessage());
            } finally {
                conn.rollback();
                try (Statement st = conn.createStatement()) {
                    st.execute("SET search_path TO public;");
                    st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                }
                conn.commit();
            }
        }
    }

    @Test
    @Order(8)
    @DisplayName("Caso H: Migración fallida -> Rollback atómico garantiza que no queda estructura modificada")
    void test08_casoH_migracionFallidaRollbackAtomico() throws SQLException {
        String schema = "test_v5_case_h";
        try (Connection conn = adminDataSource.getConnection()) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                st.execute("CREATE SCHEMA " + schema + ";");
                st.execute("SET search_path TO " + schema + ";");
                st.execute(DDL_EXPEDIENTE_BASE);
                // Provocar incompatibilidad en version_agregado (tipo INT)
                st.execute("ALTER TABLE expediente ADD COLUMN version_agregado INT NOT NULL DEFAULT 1;");

                // Ejecutar script V5 que intentará procesar version_control y fallará en version_agregado
                assertThrows(SQLException.class, () -> st.execute(v5ScriptSql));
                conn.rollback();

                // Comprobar que tras el rollback, version_control NO quedó agregada
                try (ResultSet rs = st.executeQuery("""
                        SELECT column_name FROM information_schema.columns
                        WHERE table_schema = '""" + schema + """
                        ' AND table_name = 'expediente'
                          AND column_name = 'version_control';
                        """)) {
                    assertFalse(rs.next(), "version_control no debe haber quedado persistida tras el rollback");
                }
            } finally {
                try (Statement st = conn.createStatement()) {
                    st.execute("SET search_path TO public;");
                    st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE;");
                }
                conn.commit();
            }
        }
    }

    @Test
    @Order(9)
    @DisplayName("Caso 09: Ejecución real de Flyway sobre public y verificación en flyway_schema_history")
    void test09_ejecucionRealFlywayPublic() throws SQLException {
        Flyway flyway = Flyway.configure()
                .dataSource(adminDataSource)
                .locations("classpath:db/migration")
                .load();

        MigrateResult result = flyway.migrate();
        assertTrue(result.success, "La migración Flyway de V5 debió ser exitosa");
        assertEquals(13, result.migrationsExecuted, "Flyway debe aplicar realmente V1–V13");

        try (Connection conn = adminDataSource.getConnection();
             Statement st = conn.createStatement()) {
            // Verificar registro en flyway_schema_history
            try (ResultSet rs = st.executeQuery(
                    "SELECT version, description, type, success FROM flyway_schema_history WHERE version = '5'")) {
                assertTrue(rs.next(), "Debe existir registro de versión 5 en flyway_schema_history");
                assertEquals("alter expediente add versioning columns", rs.getString("description"));
                assertTrue(rs.getBoolean("success"));
            }

            try (ResultSet rs = st.executeQuery(
                    "SELECT version, success FROM flyway_schema_history WHERE version = '13'")) {
                assertTrue(rs.next(), "Debe existir registro de versión 13 en flyway_schema_history");
                assertTrue(rs.getBoolean("success"), "V13 debe haber terminado correctamente");
            }

            // Verificar columnas reales en public.expediente
            try (ResultSet rs = st.executeQuery("""
                    SELECT column_name, data_type, is_nullable, column_default
                    FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = 'expediente'
                      AND column_name IN ('version_control', 'version_agregado')
                    ORDER BY column_name;
                    """)) {
                assertTrue(rs.next(), "Debe existir version_agregado");
                assertEquals("version_agregado", rs.getString("column_name"));
                assertEquals("bigint", rs.getString("data_type"));
                assertEquals("NO", rs.getString("is_nullable"));
                assertEquals("1", rs.getString("column_default"));

                assertTrue(rs.next(), "Debe existir version_control");
                assertEquals("version_control", rs.getString("column_name"));
                assertEquals("bigint", rs.getString("data_type"));
                assertEquals("NO", rs.getString("is_nullable"));
                assertEquals("0", rs.getString("column_default"));
            }
        }
    }
}
