package pe.gob.pj.ayacucho.reports;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

/**
 * Clase base para pruebas de integración contra PostgreSQL 16 aislado en Testcontainers 1.21.4.
 * Inicializa los roles de seguridad, permisos y aplica las migraciones Flyway V1-V7 en cada contenedor.
 */
@Testcontainers(disabledWithoutDocker = true)
public abstract class AbstractPostgreSqlIntegrationTest {

    @Container
    protected static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("reports_test_db")
            .withUsername("postgres")
            .withPassword("postgres_test_pass");

    @BeforeAll
    public static void setUpBaseInfrastructure() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }
        try (Connection conn = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement stmt = conn.createStatement()) {

            stmt.execute("DO $$\n" +
                    "BEGIN\n" +
                    "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_owner') THEN\n" +
                    "        CREATE ROLE reports_owner NOLOGIN;\n" +
                    "    END IF;\n" +
                    "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_migrator') THEN\n" +
                    "        CREATE ROLE reports_migrator WITH LOGIN PASSWORD 'migrator_pass' IN ROLE reports_owner;\n" +
                    "    END IF;\n" +
                    "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_app') THEN\n" +
                    "        CREATE ROLE reports_app WITH LOGIN PASSWORD 'app_pass' NOCREATEDB;\n" +
                    "    END IF;\n" +
                    "END\n" +
                    "$$;\n" +
                    "GRANT CONNECT, CREATE ON DATABASE " + postgres.getDatabaseName() + " TO reports_owner;\n" +
                    "GRANT CONNECT, CREATE ON DATABASE " + postgres.getDatabaseName() + " TO reports_migrator;\n" +
                    "GRANT CONNECT ON DATABASE " + postgres.getDatabaseName() + " TO reports_app;\n" +
                    "CREATE SCHEMA IF NOT EXISTS reports AUTHORIZATION reports_owner;");
        }

        Flyway flywayInstance = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass")
                .schemas("reports")
                .locations("classpath:db/migration")
                .cleanDisabled(false)
                .baselineOnMigrate(false)
                .load();

        flywayInstance.migrate();
    }
}
