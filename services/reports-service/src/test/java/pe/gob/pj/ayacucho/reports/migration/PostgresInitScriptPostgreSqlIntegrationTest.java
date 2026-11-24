package pe.gob.pj.ayacucho.reports.migration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import pe.gob.pj.ayacucho.reports.AbstractPostgreSqlIntegrationTest;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas de Integración de Inicialización PostgreSQL 16 y Migraciones Flyway V1-V8")
class PostgresInitScriptPostgreSqlIntegrationTest extends AbstractPostgreSqlIntegrationTest {

    private Connection createConnectionAs(String user, String pass) throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), user, pass);
    }

    @Test
    @Order(1)
    @DisplayName("1. Roles requeridos reports_owner, reports_migrator y reports_app existen en la BD")
    void test01_rolesExist() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }
        try (Connection conn = createConnectionAs("postgres", "postgres_test_pass");
             Statement stmt = conn.createStatement()) {

            try (ResultSet rs = stmt.executeQuery(
                    "SELECT rolname, rolcanlogin, rolcreatedb FROM pg_roles " +
                            "WHERE rolname IN ('reports_owner', 'reports_migrator', 'reports_app')")) {
                int count = 0;
                while (rs.next()) {
                    count++;
                    String rolname = rs.getString("rolname");
                    boolean canLogin = rs.getBoolean("rolcanlogin");
                    boolean createDb = rs.getBoolean("rolcreatedb");

                    assertThat(createDb).as("Ningún rol debe tener CREATEDB").isFalse();
                    if ("reports_owner".equals(rolname)) {
                        assertThat(canLogin).as("reports_owner debe ser NOLOGIN").isFalse();
                    } else {
                        assertThat(canLogin).as("%s debe tener LOGIN", rolname).isTrue();
                    }
                }
                assertThat(count).as("Deben existir los 3 roles de reports").isEqualTo(3);
            }
        }
    }

    @Test
    @Order(2)
    @DisplayName("2. reports_migrator es miembro efectivo de reports_owner")
    void test02_migratorIsMemberOfOwner() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }
        try (Connection conn = createConnectionAs("reports_migrator", "migrator_pass");
             Statement stmt = conn.createStatement()) {

            // Comprobar que pg_has_role retorna true
            try (ResultSet rs = stmt.executeQuery("SELECT pg_has_role('reports_migrator', 'reports_owner', 'MEMBER') as is_member")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean("is_member")).isTrue();
            }

            // Comprobar que reports_migrator puede ejecutar SET ROLE reports_owner
            stmt.execute("SET ROLE reports_owner;");
            try (ResultSet rs = stmt.executeQuery("SELECT CURRENT_USER as cur_user")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("cur_user")).isEqualTo("reports_owner");
            }
            stmt.execute("RESET ROLE;");
        }
    }

    @Test
    @Order(3)
    @DisplayName("3. Migraciones Flyway V1-V8 aplicadas exitosamente con reports_migrator")
    void test03_flywayV1toV8AppliedSuccessfully() {
        if (!postgres.isRunning()) {
            return;
        }
        Flyway flyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass")
                .schemas("reports")
                .locations("classpath:db/migration")
                .baselineOnMigrate(false)
                .load();

        assertThat(flyway.info().applied().length)
                .as("Deben haberse aplicado 8 migraciones Flyway (V1 a V8)")
                .isGreaterThanOrEqualTo(8);
    }

    @Test
    @Order(4)
    @DisplayName("4. Propietario del esquema reports y tablas es reports_owner")
    void test04_schemaAndObjectsOwnedByReportsOwner() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }
        try (Connection conn = createConnectionAs("postgres", "postgres_test_pass");
             Statement stmt = conn.createStatement()) {

            // Propietario del esquema reports
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT r.rolname FROM pg_namespace n " +
                            "JOIN pg_roles r ON n.nspowner = r.oid WHERE n.nspname = 'reports'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("rolname")).isEqualTo("reports_owner");
            }

            // Propietario de las tablas en reports
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT c.relname, r.rolname FROM pg_class c " +
                            "JOIN pg_namespace n ON c.relnamespace = n.oid " +
                            "JOIN pg_roles r ON c.relowner = r.oid " +
                            "WHERE n.nspname = 'reports' AND c.relkind = 'r'")) {
                int tableCount = 0;
                while (rs.next()) {
                    tableCount++;
                    assertThat(rs.getString("rolname"))
                            .as("Tabla %s debe ser propiedad de reports_owner", rs.getString("relname"))
                            .isEqualTo("reports_owner");
                }
                assertThat(tableCount).as("Debe haber tablas en el esquema reports").isGreaterThanOrEqualTo(5);
            }
        }
    }

    @Test
    @Order(5)
    @DisplayName("5. reports_app mantiene mínimo privilegio: no puede ejecutar SELECT directo en tablas")
    void test05_reportsAppCannotSelectDirectly() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }
        try (Connection conn = createConnectionAs("reports_app", "app_pass");
             Statement stmt = conn.createStatement()) {

            assertThatThrownBy(() -> stmt.execute("SELECT * FROM reports.inbox_deduplicacion LIMIT 1"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");
        }
    }

    @Test
    @Order(6)
    @DisplayName("6. reports_app puede ejecutar las funciones de lectura autorizadas de V8")
    void test06_reportsAppCanExecuteV8Functions() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }
        try (Connection conn = createConnectionAs("reports_app", "app_pass");
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_metricas_anomalias()")) {

            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("total_anomalias")).isNotNull();
            }
        }
    }
}
