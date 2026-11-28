package pe.gob.pj.ayacucho.judicial.integration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("PostgreSQL 16: precondiciones de membresía de judicial_app en V13")
class AuditoriaReporteV13RoleMembershipPostgresIntegrationTest {

    private static final String ADMIN_PASSWORD = "v13-admin-test-only";
    private static final String APP_PASSWORD = "v13-app-test-only";
    private static final AtomicInteger DATABASE_SEQUENCE = new AtomicInteger();

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_v13_test")
            .withUsername("postgres")
            .withPassword("v13-test-only");

    @BeforeAll
    static void createTestRoles() throws SQLException {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE ROLE judicial_app LOGIN PASSWORD '" + APP_PASSWORD + "'");
            statement.execute("CREATE ROLE v13_elevated NOLOGIN");
            statement.execute("CREATE ROLE v13_parent NOLOGIN");
            statement.execute("CREATE ROLE v13_flyway_admin LOGIN PASSWORD '" + ADMIN_PASSWORD + "'");
        }
    }

    @Test
    @Order(1)
    @DisplayName("V13 pasa con Flyway superusuario cuando judicial_app existe y no asume otros roles")
    void superuserFlywayAcceptsSafeRuntimeRole() throws SQLException {
        assertV13Passes(newDatabase(), false);
    }

    @Test
    @Order(2)
    @DisplayName("V13 pasa con Flyway no superusuario y SET denegado")
    void nonSuperuserFlywayAcceptsSetDeniedMembership() throws SQLException {
        grantMembership("v13_elevated", "judicial_app", false, false);
        try {
            assertV13Passes(newDatabase(), true);
            try (Connection connection = appLoginConnection(); Statement statement = connection.createStatement()) {
                assertThatThrownBy(() -> statement.execute("SET ROLE v13_elevated"))
                        .isInstanceOf(SQLException.class);
            }
        } finally {
            revokeMembership("v13_elevated", "judicial_app");
        }
    }

    @Test
    @Order(3)
    @DisplayName("V13 rechaza membresía directa con opción SET permitida")
    void rejectsDirectSetMembership() throws SQLException {
        grantMembership("v13_elevated", "judicial_app", true, false);
        try {
            assertV13Fails(newDatabase(), false, "V13 security precondition failed");
        } finally {
            revokeMembership("v13_elevated", "judicial_app");
        }
    }

    @Test
    @Order(4)
    @DisplayName("V13 rechaza membresía transitiva con opción SET permitida")
    void rejectsTransitiveSetMembership() throws SQLException {
        grantMembership("v13_elevated", "v13_parent", true, false);
        grantMembership("v13_parent", "judicial_app", true, false);
        try {
            assertV13Fails(newDatabase(), true, "V13 security precondition failed");
        } finally {
            revokeMembership("v13_parent", "judicial_app");
            revokeMembership("v13_elevated", "v13_parent");
        }
    }

    @Test
    @Order(5)
    @DisplayName("V13 rechaza judicial_app ausente aunque Flyway sea superusuario o no superusuario")
    void rejectsMissingRuntimeRoleForBothFlywayUsers() throws SQLException {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.execute("DROP ROLE judicial_app");
        }
        try {
            assertV13Fails(newDatabase(), false, "runtime role judicial_app does not exist");
            assertV13Fails(newDatabase(), true, "runtime role judicial_app does not exist");
        } finally {
            try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
                statement.execute("CREATE ROLE judicial_app LOGIN PASSWORD '" + APP_PASSWORD + "'");
            }
        }
    }

    @Test
    @Order(6)
    @DisplayName("V13 rechaza judicial_app superusuario")
    void rejectsRuntimeSuperuser() throws SQLException {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.execute("ALTER ROLE judicial_app SUPERUSER");
        }
        try {
            assertV13Fails(newDatabase(), false, "judicial_app must not be a superuser");
        } finally {
            try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
                statement.execute("ALTER ROLE judicial_app NOSUPERUSER");
            }
        }
    }

    private static String newDatabase() throws SQLException {
        String name = "v13_case_" + DATABASE_SEQUENCE.incrementAndGet();
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + name + " OWNER "
                    + (DATABASE_SEQUENCE.get() % 2 == 0 ? "v13_flyway_admin" : "postgres"));
        }
        return name;
    }

    private static void assertV13Passes(String database, boolean nonSuperuserFlyway) {
        Flyway flyway = flyway(database, nonSuperuserFlyway);
        flyway.baseline();
        flyway.migrate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("13");
    }

    private static void assertV13Fails(String database, boolean nonSuperuserFlyway, String expectedMessage) {
        Flyway flyway = flyway(database, nonSuperuserFlyway);
        flyway.baseline();
        assertThatThrownBy(flyway::migrate)
                .hasStackTraceContaining(expectedMessage);
    }

    private static Flyway flyway(String database, boolean nonSuperuser) {
        String jdbcUrl = POSTGRES.getJdbcUrl().replace("/judicial_v13_test", "/" + database);
        String user = nonSuperuser ? "v13_flyway_admin" : POSTGRES.getUsername();
        String password = nonSuperuser ? ADMIN_PASSWORD : POSTGRES.getPassword();
        return Flyway.configure()
                .dataSource(jdbcUrl, user, password)
                .locations("classpath:db/migration")
                .schemas("public")
                .defaultSchema("public")
                .baselineVersion("12")
                .load();
    }

    private static void grantMembership(String grantedRole, String member, boolean set, boolean inherit)
            throws SQLException {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.execute("GRANT " + grantedRole + " TO " + member + " WITH SET "
                    + (set ? "TRUE" : "FALSE") + ", INHERIT " + (inherit ? "TRUE" : "FALSE"));
        }
    }

    private static void revokeMembership(String grantedRole, String member) throws SQLException {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.execute("REVOKE " + grantedRole + " FROM " + member);
        }
    }

    private static Connection adminConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection appLoginConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), "judicial_app", APP_PASSWORD);
    }
}
