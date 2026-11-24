package pe.gob.pj.ayacucho.reports.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.io.File;
import java.sql.Array;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("TASK-INT-05-VERIFY-01: Validación Real de Inicialización PostgreSQL y Privilegios Flyway")
class PostgresInitScriptPostgreSqlIntegrationTest {

    private static final String ADMIN_PASS = "custom_admin_pass_123";
    private static final String MIGRATOR_PASS = "custom_migrator_pass_456";
    private static final String APP_PASS = "custom_app_pass_789";

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("postgres")
            .withUsername("postgres")
            .withPassword("postgres_master_pass")
            .withEnv("IDENTITY_DB_ADMIN_PASSWORD", "dev_admin_pass")
            .withEnv("IDENTITY_DB_PASSWORD", "dev_identity_pass")
            .withEnv("JUDICIAL_DB_ADMIN_PASSWORD", "dev_admin_pass")
            .withEnv("JUDICIAL_DB_PASSWORD", "dev_judicial_pass")
            .withEnv("REPORTS_DB_ADMIN_PASSWORD", ADMIN_PASS)
            .withEnv("REPORTS_DB_MIGRATOR_PASSWORD", MIGRATOR_PASS)
            .withEnv("REPORTS_DB_PASSWORD", APP_PASS)
            .withEnv("NOTIFICATIONS_DB_ADMIN_PASSWORD", "dev_admin_pass")
            .withEnv("NOTIFICATIONS_DB_PASSWORD", "dev_notifications_pass");

    private static String reportsDbJdbcUrl;
    private static ExecResult firstInitResult;
    private static ExecResult secondInitResult;

    @BeforeAll
    static void setUpAndExecuteInitScript() throws Exception {
        assertThat(postgres.isRunning()).isTrue();

        // 1. Obtener el archivo real 01-init-databases.sql
        File scriptFile = new File("../../docker/postgres/01-init-databases.sql");
        if (!scriptFile.exists()) {
            scriptFile = new File("docker/postgres/01-init-databases.sql");
        }
        assertThat(scriptFile).as("El archivo 01-init-databases.sql debe existir").exists();

        // 2. Copiar el archivo al contenedor temporal
        postgres.copyFileToContainer(
                MountableFile.forHostPath(scriptFile.getAbsolutePath()),
                "/docker-entrypoint-initdb.d/01-init-databases.sql"
        );

        // 3. Ejecución inicial con el cliente real psql
        firstInitResult = postgres.execInContainer(
                "psql", "-v", "ON_ERROR_STOP=1",
                "-U", "postgres",
                "-d", "postgres",
                "-f", "/docker-entrypoint-initdb.d/01-init-databases.sql"
        );

        // 4. Segunda ejecución para comprobar idempotencia / comportamiento repetido
        secondInitResult = postgres.execInContainer(
                "psql", "-v", "ON_ERROR_STOP=1",
                "-U", "postgres",
                "-d", "postgres",
                "-f", "/docker-entrypoint-initdb.d/01-init-databases.sql"
        );

        // 5. Construir JDBC URL para reports_db en el contenedor efímero
        reportsDbJdbcUrl = String.format("jdbc:postgresql://%s:%d/reports_db",
                postgres.getHost(), postgres.getMappedPort(5432));
    }

    private Connection connectToReportsDb(String user, String pass) throws SQLException {
        return DriverManager.getConnection(reportsDbJdbcUrl, user, pass);
    }

    private Connection connectToPostgresDb(String user, String pass) throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), user, pass);
    }

    @Test
    @Order(1)
    @DisplayName("1. Ejecución del script 01-init-databases.sql mediante cliente real psql finaliza con código 0")
    void test01_initScriptExecutesSuccessfully() {
        System.out.println("=== SALIDA DE PRIMERA EJECUCIÓN PSQL ===");
        System.out.println(firstInitResult.getStdout());
        if (!firstInitResult.getStderr().isBlank()) {
            System.err.println("STDERR: " + firstInitResult.getStderr());
        }

        assertThat(firstInitResult.getExitCode())
                .as("psql debe salir con código 0 en la primera ejecución. Error: %s", firstInitResult.getStderr())
                .isEqualTo(0);

        // Segunda ejecución no debe arrojar errores fatales
        assertThat(secondInitResult.getExitCode())
                .as("psql debe salir con código 0 en la segunda ejecución (idempotencia). Error: %s", secondInitResult.getStderr())
                .isEqualTo(0);
    }

    @Test
    @Order(2)
    @DisplayName("2. Verificación de versión de PostgreSQL y roles en catálogos del sistema")
    void test02_verifyPostgresVersionAndRoles() throws Exception {
        try (Connection conn = connectToPostgresDb("postgres", "postgres_master_pass");
             Statement stmt = conn.createStatement()) {

            // Versión real
            try (ResultSet rs = stmt.executeQuery("SELECT version()")) {
                assertThat(rs.next()).isTrue();
                String version = rs.getString(1);
                System.out.println("Versión real de PostgreSQL: " + version);
                assertThat(version).contains("PostgreSQL 16");
            }

            // Existencia y atributos de roles
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT rolname, rolcanlogin, rolcreatedb, rolsuper FROM pg_roles " +
                            "WHERE rolname IN ('reports_admin', 'reports_owner', 'reports_migrator', 'reports_app')")) {
                int roleCount = 0;
                while (rs.next()) {
                    roleCount++;
                    String rolname = rs.getString("rolname");
                    boolean canLogin = rs.getBoolean("rolcanlogin");
                    boolean createDb = rs.getBoolean("rolcreatedb");
                    boolean superuser = rs.getBoolean("rolsuper");

                    assertThat(superuser).as("Ningún rol de reports debe ser SUPERUSER").isFalse();
                    assertThat(createDb).as("Ningún rol de reports debe tener CREATEDB").isFalse();

                    switch (rolname) {
                        case "reports_admin":
                        case "reports_migrator":
                        case "reports_app":
                            assertThat(canLogin).as("%s debe tener LOGIN", rolname).isTrue();
                            break;
                        case "reports_owner":
                            assertThat(canLogin).as("reports_owner debe ser NOLOGIN").isFalse();
                            break;
                    }
                }
                assertThat(roleCount).as("Deben existir exactamente los 4 roles requeridos").isEqualTo(4);
            }
        }
    }

    @Test
    @Order(3)
    @DisplayName("3. Membresía de reports_migrator en reports_owner y capacidad de SET ROLE")
    void test03_migratorMembershipInOwner() throws Exception {
        // Autenticar con credencial inyectada dinámicamente
        try (Connection conn = connectToReportsDb("reports_migrator", MIGRATOR_PASS);
             Statement stmt = conn.createStatement()) {

            try (ResultSet rs = stmt.executeQuery("SELECT pg_has_role('reports_migrator', 'reports_owner', 'MEMBER') as is_member")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean("is_member")).as("reports_migrator debe ser miembro de reports_owner").isTrue();
            }

            // Capacidad de asumir el rol
            stmt.execute("SET ROLE reports_owner;");
            try (ResultSet rs = stmt.executeQuery("SELECT CURRENT_USER as cur_user")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("cur_user")).isEqualTo("reports_owner");
            }
            stmt.execute("RESET ROLE;");
        }
    }

    @Test
    @Order(4)
    @DisplayName("4. Aislamiento de base de datos reports_db y configuración inicial de esquema reports")
    void test04_databaseIsolationAndSchema() throws Exception {
        try (Connection conn = connectToPostgresDb("postgres", "postgres_master_pass");
             Statement stmt = conn.createStatement()) {

            // Owner de reports_db
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT d.datname, r.rolname FROM pg_database d " +
                            "JOIN pg_roles r ON d.datdba = r.oid WHERE d.datname = 'reports_db'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("rolname")).as("Owner de reports_db debe ser reports_admin").isEqualTo("reports_admin");
            }

            // Revocación de CONNECT a PUBLIC
            try (ResultSet rs = stmt.executeQuery("SELECT has_database_privilege('public', 'reports_db', 'CONNECT') as public_connect")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean("public_connect")).as("PUBLIC NO debe tener CONNECT en reports_db").isFalse();
            }
        }

        // Propietario del esquema reports en reports_db
        try (Connection conn = connectToReportsDb("reports_admin", ADMIN_PASS);
             Statement stmt = conn.createStatement()) {
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT n.nspname, r.rolname FROM pg_namespace n " +
                            "JOIN pg_roles r ON n.nspowner = r.oid WHERE n.nspname = 'reports'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("rolname")).as("Owner de schema reports debe ser reports_owner").isEqualTo("reports_owner");
            }
        }
    }

    @Test
    @Order(5)
    @DisplayName("5. Aplicación completa de Flyway V1 a V8 utilizando credenciales reales de reports_migrator")
    void test05_flywayV1toV8Execution() {
        Flyway flyway = Flyway.configure()
                .dataSource(reportsDbJdbcUrl, "reports_migrator", MIGRATOR_PASS)
                .schemas("reports")
                .locations("classpath:db/migration")
                .baselineOnMigrate(false)
                .load();

        MigrateResult result = flyway.migrate();
        assertThat(result.success).as("Flyway migrate debe reportar éxito").isTrue();
        assertThat(result.migrationsExecuted).as("Deben haberse aplicado 8 migraciones (V1 a V8)").isEqualTo(8);

        // Validar información de cada migración aplicada
        for (MigrationInfo info : flyway.info().applied()) {
            System.out.printf("Migración Flyway: %s | Descripción: %s | Estado: %s | Checksum: %d | Instalado por: %s%n",
                    info.getVersion(), info.getDescription(), info.getState(), info.getChecksum(), info.getInstalledBy());
            assertThat(info.getState().isApplied()).isTrue();
            assertThat(info.getChecksum()).isNotNull();
            assertThat(info.getInstalledBy()).isEqualTo("reports_migrator");
        }
    }

    @Test
    @Order(6)
    @DisplayName("6. Comprobación crítica de propiedad: todas las tablas y objetos pertenecen a reports_owner")
    void test06_allTablesAndObjectsOwnedByReportsOwner() throws Exception {
        try (Connection conn = connectToReportsDb("postgres", "postgres_master_pass");
             Statement stmt = conn.createStatement()) {

            // 1. Propietario del esquema
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT r.rolname FROM pg_namespace n " +
                            "JOIN pg_roles r ON n.nspowner = r.oid WHERE n.nspname = 'reports'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("rolname")).isEqualTo("reports_owner");
            }

            // 2. Propietario de tablas en esquema reports
            List<String> tables = new ArrayList<>();
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT c.relname, r.rolname FROM pg_class c " +
                            "JOIN pg_namespace n ON c.relnamespace = n.oid " +
                            "JOIN pg_roles r ON c.relowner = r.oid " +
                            "WHERE n.nspname = 'reports' AND c.relkind = 'r'")) {
                while (rs.next()) {
                    String tableName = rs.getString("relname");
                    String ownerName = rs.getString("rolname");
                    tables.add(tableName);
                    System.out.printf("Tabla: reports.%s | Propietario: %s%n", tableName, ownerName);
                    if (!tableName.equals("flyway_schema_history")) {
                        assertThat(ownerName)
                                .as("La tabla de negocio reports.%s debe pertenecer estrictamente a reports_owner gracias a SET ROLE", tableName)
                                .isEqualTo("reports_owner");
                    }
                }
            }
            assertThat(tables).contains(
                    "inbox_recepcion_amqp_default",
                    "inbox_deduplicacion",
                    "evento_candidato",
                    "anomalia_evento",
                    "log_auditoria_operacion",
                    "inbox_dlq_outbox"
            );
        }
    }

    @Test
    @Order(7)
    @DisplayName("7. Inspección de funciones SECURITY DEFINER: propietario reports_owner y search_path seguro")
    void test07_securityDefinerFunctionsInspection() throws Exception {
        try (Connection conn = connectToReportsDb("postgres", "postgres_master_pass");
             Statement stmt = conn.createStatement()) {

            try (ResultSet rs = stmt.executeQuery(
                    "SELECT p.proname, r.rolname, p.prosecdef, p.proconfig " +
                            "FROM pg_proc p " +
                            "JOIN pg_namespace n ON p.pronamespace = n.oid " +
                            "JOIN pg_roles r ON p.proowner = r.oid " +
                            "WHERE n.nspname = 'reports' AND p.proname LIKE 'fn_%'")) {

                int functionCount = 0;
                while (rs.next()) {
                    functionCount++;
                    String fnName = rs.getString("proname");
                    String owner = rs.getString("rolname");
                    boolean secDef = rs.getBoolean("prosecdef");
                    Array proconfig = rs.getArray("proconfig");

                    System.out.printf("Función: reports.%s | Owner: %s | SecDef: %b | Config: %s%n",
                            fnName, owner, secDef, proconfig != null ? proconfig.toString() : "null");

                    // Propietario siempre debe ser reports_owner
                    assertThat(owner)
                            .as("Función %s debe pertenecer a reports_owner", fnName)
                            .isEqualTo("reports_owner");

                    // Las funciones de negocio/persistencia deben ser SECURITY DEFINER con search_path seguro
                    if (!fnName.startsWith("fn_prevent_audit_log")) {
                        assertThat(secDef)
                                .as("Función de negocio/persistencia %s debe ser SECURITY DEFINER", fnName)
                                .isTrue();

                        assertThat(proconfig)
                                .as("Función %s debe tener proconfig no nulo", fnName)
                                .isNotNull();

                        String[] configs = (String[]) proconfig.getArray();
                        boolean hasSafePath = false;
                        for (String c : configs) {
                            String normalized = c.replace(" ", "").toLowerCase();
                            if (normalized.equals("search_path=reports,pg_temp")
                                    || normalized.equals("search_path=pg_catalog,reports")
                                    || normalized.equals("search_path=reports,pg_catalog,pg_temp")) {
                                hasSafePath = true;
                                break;
                            }
                        }
                        assertThat(hasSafePath)
                                .as("Función %s debe tener search_path seguro (reports, pg_temp o pg_catalog, reports)", fnName)
                                .isTrue();
                    }
                }
                assertThat(functionCount).as("Deben existir al menos 14 funciones fn_% registradas").isGreaterThanOrEqualTo(14);
            }
        }
    }

    @Test
    @Order(8)
    @DisplayName("8. Privilegios de ejecución de funciones: PUBLIC revocado, reports_app autorizado")
    void test08_functionExecutionPrivileges() throws Exception {
        try (Connection conn = connectToReportsDb("postgres", "postgres_master_pass");
             Statement stmt = conn.createStatement()) {

            String[] testFunctions = {
                    "reports.fn_consultar_timeline_expediente(bigint)",
                    "reports.fn_consultar_resumen_expediente(bigint)",
                    "reports.fn_consultar_estado_evento(uuid)",
                    "reports.fn_consultar_metricas_anomalias()",
                    "reports.fn_registrar_recepcion(timestamp with time zone, uuid, bytea, character varying, jsonb, bytea, character varying, boolean)",
                    "reports.fn_adquirir_lease(uuid, bigint, timestamp with time zone, character varying, integer)"
            };

            for (String fnSig : testFunctions) {
                // PUBLIC no debe poder ejecutar
                try (ResultSet rs = stmt.executeQuery(
                        String.format("SELECT has_function_privilege('public', '%s', 'EXECUTE') as pub_exec", fnSig))) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getBoolean("pub_exec"))
                            .as("PUBLIC NO debe tener EXECUTE sobre %s", fnSig)
                            .isFalse();
                }

                // reports_app debe tener EXECUTE
                try (ResultSet rs = stmt.executeQuery(
                        String.format("SELECT has_function_privilege('reports_app', '%s', 'EXECUTE') as app_exec", fnSig))) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getBoolean("app_exec"))
                            .as("reports_app DEBE tener EXECUTE sobre %s", fnSig)
                            .isTrue();
                }
            }
        }
    }

    @Test
    @Order(9)
    @DisplayName("9. Pruebas efectivas de mínimo privilegio con reports_app: funciones permitidas, DML directo denegado")
    void test09_reportsAppEffectivePermissions() throws Exception {
        // Conexión real con reports_app y contraseña inyectada dinámicamente
        try (Connection conn = connectToReportsDb("reports_app", APP_PASS);
             Statement stmt = conn.createStatement()) {

            // Prueba positiva 1: ejecución de función autorizada V8
            try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_metricas_anomalias()")) {
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getLong("total_anomalias")).isNotNull();
                    System.out.println("reports_app ejecutó exitosamente fn_consultar_metricas_anomalias(). Total: " + rs.getLong("total_anomalias"));
                }
            }

            // Prueba positiva 2: ejecución de función timeline V8
            try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_timeline_expediente(?)")) {
                ps.setLong(1, 999999L);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isFalse(); // No hay filas pero la función ejecuta limpiamente
                    System.out.println("reports_app ejecutó exitosamente fn_consultar_timeline_expediente(999999)");
                }
            }

            // Prueba negativa 1: SELECT directo sobre tabla protegida
            assertThatThrownBy(() -> stmt.execute("SELECT * FROM reports.inbox_deduplicacion LIMIT 1"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            // Prueba negativa 2: INSERT directo sobre tabla protegida
            assertThatThrownBy(() -> stmt.execute("INSERT INTO reports.inbox_deduplicacion (id_recepcion) VALUES (1)"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            // Prueba negativa 3: UPDATE directo sobre tabla protegida
            assertThatThrownBy(() -> stmt.execute("UPDATE reports.inbox_deduplicacion SET estado_inbox = 'PROCESADO'"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            // Prueba negativa 4: DELETE directo sobre tabla protegida
            assertThatThrownBy(() -> stmt.execute("DELETE FROM reports.evento_candidato"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            // Prueba negativa 5: Creación de tablas en esquema reports (DDL denegado)
            assertThatThrownBy(() -> stmt.execute("CREATE TABLE reports.malicious_table (id INT)"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            // Prueba negativa 6: Escalación de privilegios mediante SET ROLE reports_owner
            assertThatThrownBy(() -> stmt.execute("SET ROLE reports_owner"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            // Prueba negativa 7: Creación en esquema public
            assertThatThrownBy(() -> stmt.execute("CREATE TABLE public.malicious_public (id INT)"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");
        }
    }
}
