package pe.gob.pj.ayacucho.identity.bootstrap;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.logging.LoggingSystem;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.identity.IdentityServiceApplication;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Ejecuta el comando de bootstrap por la misma ruta que en despliegue ({@link IdentityServiceApplication} con el
 * perfil {@code bootstrap-admin}) contra PostgreSQL 16 real, con el modelo de privilegios de
 * {@code docker/postgres/01-init-databases.sql}:
 * <ul>
 *   <li>el superusuario del contenedor solo prepara roles y bases (como el script de inicialización);</li>
 *   <li>{@code identity_admin} (sin superusuario, dueño de la base) aplica las migraciones Flyway;</li>
 *   <li>{@code identity_app} ejecuta el comando, con las concesiones del script más las de V7.</li>
 * </ul>
 * El perfil desactiva Flyway, así que las migraciones se aplican antes, como en despliegue. La única diferencia con
 * el comando real es {@code app.bootstrap-admin.exit-on-completion=false}, para no terminar la JVM de pruebas.
 * Cada escenario con estado propio (flujo principal, concurrencia, rollback) usa una base aislada porque la tabla
 * de auditoría es de solo inserción.
 */
@Testcontainers(disabledWithoutDocker = true)
@ExtendWith(OutputCaptureExtension.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Bootstrap del primer administrador como identity_app contra PostgreSQL real (Testcontainers)")
class BootstrapAdminPostgresIntegrationTest {

    private static final String PASSWORD = "Clave-Bootstrap-Sintetica-2026";
    private static final String ADMIN_ROLE_PASSWORD = "admin_test_pass";
    private static final String APP_ROLE_PASSWORD = "app_test_pass";

    private static final String MAIN_DB = "identity_bootstrap_main";
    private static final String CONCURRENCY_DB = "identity_bootstrap_concurrency";
    private static final String ROLLBACK_DB = "identity_bootstrap_rollback";

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("postgres_setup")
            .withUsername("postgres")
            .withPassword("postgres_test_pass");

    @TempDir
    static Path secretsDir;

    private static Path passwordFile;

    @BeforeAll
    static void setUp() throws Exception {
        // Otras clases de prueba del mismo JVM dejan inicializado el sistema de logs con su propia consola; sin
        // reiniciarlo, el primer contexto de esta clase no se registra en la salida capturada (firstRun… quedaba
        // vacío en CI). Es lo mismo que hace Spring Boot al cerrar cada contexto antes del siguiente.
        LoggingSystem.get(BootstrapAdminPostgresIntegrationTest.class.getClassLoader()).cleanUp();

        passwordFile = secretsDir.resolve("bootstrap_admin_password");
        Files.writeString(passwordFile, PASSWORD + "\n");
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(passwordFile, PosixFilePermissions.fromString("rw-------"));
        }

        // Roles de 01-init-databases.sql: LOGIN, NOCREATEDB y sin superusuario.
        superuserExecute("postgres_setup",
                "CREATE ROLE identity_admin WITH LOGIN PASSWORD '" + ADMIN_ROLE_PASSWORD + "' NOCREATEDB",
                "CREATE ROLE identity_app WITH LOGIN PASSWORD '" + APP_ROLE_PASSWORD + "' NOCREATEDB");

        for (String database : List.of(MAIN_DB, CONCURRENCY_DB, ROLLBACK_DB)) {
            prepareDatabase(database);
        }
    }

    // ── Modelo de privilegios ──────────────────────────────────────────────────────────────────────────────

    @Test
    @Order(0)
    @DisplayName("identity_app no es superusuario y tiene exactamente las concesiones que necesita el bootstrap")
    void identityAppPrivileges() {
        JdbcTemplate su = superuserJdbc(MAIN_DB);

        assertThat(su.queryForObject(
                "SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolbypassrls FROM pg_roles WHERE rolname = 'identity_app'",
                Boolean.class)).isFalse();
        assertThat(su.queryForObject(
                "SELECT rolsuper FROM pg_roles WHERE rolname = 'identity_admin'", Boolean.class)).isFalse();

        // SELECT ... FOR UPDATE sobre rol exige SELECT y UPDATE
        assertThat(tablePrivilege(su, "rol", "SELECT")).isTrue();
        assertThat(tablePrivilege(su, "rol", "UPDATE")).isTrue();
        for (String table : List.of("usuario", "usuario_rol", "auditoria_identity")) {
            assertThat(tablePrivilege(su, table, "INSERT")).as("INSERT en " + table).isTrue();
            assertThat(tablePrivilege(su, table, "SELECT")).as("SELECT en " + table).isTrue();
        }
        assertThat(su.queryForObject(
                "SELECT has_sequence_privilege('identity_app', 'auditoria_identity_id_auditoria_seq', 'USAGE')",
                Boolean.class)).isTrue();

        // V7 sigue vigente: la auditoría es de solo inserción para identity_app (no se relajó nada)
        for (String privilege : List.of("UPDATE", "DELETE", "TRUNCATE")) {
            assertThat(tablePrivilege(su, "auditoria_identity", privilege)).as(privilege + " en auditoria_identity")
                    .isFalse();
        }

        // Comprobación directa: identity_app puede bloquear la fila del rol con FOR UPDATE
        JdbcTemplate app = appJdbc(MAIN_DB);
        assertThat(app.queryForObject(
                "SELECT nombre_rol FROM rol WHERE nombre_rol = 'ADMINISTRADOR' FOR UPDATE", String.class))
                .isEqualTo("ADMINISTRADOR");
    }

    // ── Flujo principal ────────────────────────────────────────────────────────────────────────────────────

    @Test
    @Order(1)
    @DisplayName("Primera ejecución como identity_app: sin servidor web ni Flyway, crea el administrador y termina con 0")
    void firstRunCreatesAdministrator(CapturedOutput output) {
        runCommand(MAIN_DB, Map.of(), context -> {
            assertThat(context).isNotInstanceOf(WebServerApplicationContext.class);
            assertThat(context).isNotInstanceOf(WebApplicationContext.class);
            assertThat(context.getBeanNamesForType(Flyway.class)).isEmpty();
            assertThat(new JdbcTemplate(context.getBean(DataSource.class))
                    .queryForObject("SELECT current_user", String.class)).isEqualTo("identity_app");
            assertThat(context.getBean(BootstrapAdminRunner.class).exitCode()).isZero();

            JdbcTemplate su = superuserJdbc(MAIN_DB);
            Map<String, Object> user = su.queryForMap(
                    "SELECT id_usuario, username, correo, nombres, apellidos, estado, password_hash FROM usuario");
            assertThat(user.get("username")).isEqualTo("admin.demo");
            assertThat(user.get("correo")).isEqualTo("admin.demo@ejemplo.invalid");
            assertThat(user.get("nombres")).isEqualTo("Administradora");
            assertThat(user.get("apellidos")).isEqualTo("De Demostración");
            assertThat(user.get("estado")).isEqualTo(true);

            String hash = (String) user.get("password_hash");
            assertThat(hash).startsWith("$argon2id$").doesNotContain(PASSWORD);
            PasswordEncoder encoder = context.getBean(PasswordEncoder.class);
            assertThat(encoder.matches(PASSWORD, hash)).isTrue();
            assertThat(encoder.matches(PASSWORD + "x", hash)).isFalse();

            List<Map<String, Object>> roles = su.queryForList(
                    "SELECT r.nombre_rol, ur.asignado_por FROM usuario_rol ur JOIN rol r ON r.id_rol = ur.id_rol");
            assertThat(roles).hasSize(1);
            assertThat(roles.get(0).get("nombre_rol")).isEqualTo("ADMINISTRADOR");
            assertThat(roles.get(0).get("asignado_por")).isNull();

            Map<String, Object> audit = su.queryForMap(
                    "SELECT id_usuario_operacion, nombre_usuario_operacion, operacion, entidad, id_entidad, "
                            + "detalles::text AS detalles, direccion_ip FROM auditoria_identity");
            assertThat(audit.get("id_usuario_operacion")).isNull();
            assertThat(audit.get("nombre_usuario_operacion")).isEqualTo("BOOTSTRAP");
            assertThat(audit.get("operacion")).isEqualTo("USUARIO_CREADO");
            assertThat(audit.get("entidad")).isEqualTo("usuario");
            assertThat(audit.get("id_entidad")).isEqualTo(user.get("id_usuario").toString());
            assertThat(audit.get("direccion_ip")).isNull();
            assertThat((String) audit.get("detalles"))
                    .contains("admin.demo", "ADMINISTRADOR", "bootstrap-admin")
                    .doesNotContain(PASSWORD)
                    .doesNotContain(hash);
        });

        assertThat(output.getAll()).doesNotContain(PASSWORD).contains("Bootstrap completado");
    }

    @Test
    @Order(2)
    @DisplayName("Segunda ejecución: rechazada con código 2 porque ya existe un administrador activo; no escribe nada")
    void secondRunIsRejected(CapturedOutput output) {
        runCommand(MAIN_DB, Map.of(
                "app.bootstrap-admin.username", "otro.admin",
                "app.bootstrap-admin.correo", "otro.admin@ejemplo.invalid"
        ), context -> assertThat(context.getBean(BootstrapAdminRunner.class).exitCode())
                .isEqualTo(BootstrapAdminException.Reason.ADMIN_ALREADY_EXISTS.exitCode()));

        assertThat(count(MAIN_DB, "usuario")).isEqualTo(1);
        assertThat(count(MAIN_DB, "usuario_rol")).isEqualTo(1);
        assertThat(count(MAIN_DB, "auditoria_identity")).isEqualTo(1);
        assertThat(output.getAll()).contains("ADMIN_ALREADY_EXISTS").doesNotContain(PASSWORD);
    }

    @Test
    @Order(3)
    @DisplayName("Validaciones de CreateUserRequest: datos inválidos se rechazan con código 3 sin escribir nada")
    void invalidInputIsRejected(CapturedOutput output) {
        runCommand(MAIN_DB, Map.of(
                "app.bootstrap-admin.username", "no válido@",
                "app.bootstrap-admin.correo", "no-es-correo"
        ), context -> assertThat(context.getBean(BootstrapAdminRunner.class).exitCode())
                .isEqualTo(BootstrapAdminException.Reason.INVALID_INPUT.exitCode()));

        assertThat(output.getAll()).contains("username:").contains("correo:").doesNotContain(PASSWORD);
        assertThat(count(MAIN_DB, "usuario")).isEqualTo(1);
        assertThat(count(MAIN_DB, "auditoria_identity")).isEqualTo(1);
    }

    @Test
    @Order(4)
    @DisplayName("Servicio: aplica las mismas reglas de longitud de contraseña y no las revela en el mensaje")
    void serviceValidatesPasswordWithoutLeakingIt() {
        runCommand(MAIN_DB, Map.of(), context -> {
            BootstrapAdminService service = context.getBean(BootstrapAdminService.class);
            String shortPassword = "Corta1";
            assertThatThrownBy(() -> service.createFirstAdministrator(
                    "Ana", "Pérez", "ana.demo", "ana.demo@ejemplo.invalid", shortPassword))
                    .isInstanceOf(BootstrapAdminException.class)
                    .hasMessageContaining("password:")
                    .hasMessageNotContaining(shortPassword);

            String longPassword = "L".repeat(129);
            assertThatThrownBy(() -> service.createFirstAdministrator(
                    "Ana", "Pérez", "ana.demo", "ana.demo@ejemplo.invalid", longPassword))
                    .isInstanceOf(BootstrapAdminException.class)
                    .hasMessageContaining("password:");
        });
        assertThat(count(MAIN_DB, "usuario")).isEqualTo(1);
    }

    @Test
    @Order(5)
    @DisplayName("Conflicto de usuario: código 5 y el log no contiene el usuario ni el correo")
    void userConflictDoesNotLogPersonalData(CapturedOutput output) {
        // Sin administradores activos, para llegar a la comprobación de unicidad
        superuserJdbc(MAIN_DB).update("UPDATE usuario SET estado = false WHERE username = 'admin.demo'");
        try {
            runCommand(MAIN_DB, Map.of(
                    "app.bootstrap-admin.username", "Admin.Demo",
                    "app.bootstrap-admin.correo", "persona.unica@ejemplo.invalid"
            ), context -> assertThat(context.getBean(BootstrapAdminRunner.class).exitCode())
                    .isEqualTo(BootstrapAdminException.Reason.USER_CONFLICT.exitCode()));

            String rejection = output.getAll().lines()
                    .filter(line -> line.contains("Bootstrap rechazado [USER_CONFLICT]"))
                    .findFirst().orElseThrow();
            assertThat(rejection).doesNotContainIgnoringCase("admin.demo")
                    .doesNotContain("persona.unica");
            assertThat(count(MAIN_DB, "usuario")).isEqualTo(1);
        } finally {
            superuserJdbc(MAIN_DB).update("UPDATE usuario SET estado = true WHERE username = 'admin.demo'");
        }
    }

    @Test
    @Order(6)
    @DisplayName("Sin administradores activos (el existente desactivado) el bootstrap vuelve a estar permitido")
    void allowedAgainWhenNoActiveAdministrator() {
        superuserJdbc(MAIN_DB).update("UPDATE usuario SET estado = false WHERE username = 'admin.demo'");

        runCommand(MAIN_DB, Map.of(
                "app.bootstrap-admin.username", "admin.recuperado",
                "app.bootstrap-admin.correo", "admin.recuperado@ejemplo.invalid"
        ), context -> assertThat(context.getBean(BootstrapAdminRunner.class).exitCode()).isZero());

        assertThat(count(MAIN_DB, "usuario")).isEqualTo(2);
        assertThat(superuserJdbc(MAIN_DB).queryForObject(
                "SELECT COUNT(*) FROM auditoria_identity WHERE nombre_usuario_operacion = 'BOOTSTRAP'", Long.class))
                .isEqualTo(2);
    }

    // ── Concurrencia ───────────────────────────────────────────────────────────────────────────────────────

    @Test
    @Order(10)
    @DisplayName("Concurrencia: dos comandos simultáneos esperan el mismo bloqueo; gana exactamente uno y el otro recibe 2")
    void concurrentRunsCreateExactlyOneAdministrator() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (Connection blocker = DriverManager.getConnection(
                jdbcUrl(CONCURRENCY_DB), "identity_admin", ADMIN_ROLE_PASSWORD)) {
            // Un tercero retiene el bloqueo de la fila ADMINISTRADOR para forzar que ambos comandos coincidan en él
            blocker.setAutoCommit(false);
            try (Statement stmt = blocker.createStatement()) {
                stmt.executeQuery("SELECT id_rol FROM rol WHERE nombre_rol = 'ADMINISTRADOR' FOR UPDATE").close();
            }

            List<Future<Integer>> runs = new ArrayList<>();
            runs.add(executor.submit(commandExitCode(Map.of(
                    "app.bootstrap-admin.username", "admin.uno",
                    "app.bootstrap-admin.correo", "admin.uno@ejemplo.invalid"))));
            runs.add(executor.submit(commandExitCode(Map.of(
                    "app.bootstrap-admin.username", "admin.dos",
                    "app.bootstrap-admin.correo", "admin.dos@ejemplo.invalid"))));

            awaitSessionsWaitingForLock(CONCURRENCY_DB, 2, Duration.ofSeconds(120));
            blocker.commit();

            List<Integer> codes = new ArrayList<>();
            for (Future<Integer> run : runs) {
                codes.add(run.get(120, TimeUnit.SECONDS));
            }
            assertThat(codes).containsExactlyInAnyOrder(0,
                    BootstrapAdminException.Reason.ADMIN_ALREADY_EXISTS.exitCode());
        } finally {
            executor.shutdownNow();
        }

        JdbcTemplate su = superuserJdbc(CONCURRENCY_DB);
        assertThat(su.queryForObject(
                "SELECT COUNT(*) FROM usuario u JOIN usuario_rol ur ON ur.id_usuario = u.id_usuario "
                        + "JOIN rol r ON r.id_rol = ur.id_rol WHERE r.nombre_rol = 'ADMINISTRADOR' AND u.estado",
                Long.class)).isEqualTo(1);
        assertThat(count(CONCURRENCY_DB, "usuario")).isEqualTo(1);
        assertThat(count(CONCURRENCY_DB, "auditoria_identity")).isEqualTo(1);
    }

    // ── Rollback ───────────────────────────────────────────────────────────────────────────────────────────

    @Test
    @Order(20)
    @DisplayName("Rollback: si falla el INSERT de auditoría no quedan usuario ni asociación de rol (código 1)")
    void auditFailureRollsBackEverything(CapturedOutput output) {
        // Solo en esta base aislada: se retira a identity_app el INSERT en auditoría para provocar el fallo real
        // dentro de la transacción. No se tocan triggers ni migraciones.
        superuserExecute(ROLLBACK_DB, "REVOKE INSERT ON TABLE auditoria_identity FROM identity_app");

        runCommand(ROLLBACK_DB, Map.of(), context ->
                assertThat(context.getBean(BootstrapAdminRunner.class).exitCode()).isEqualTo(1));

        assertThat(count(ROLLBACK_DB, "usuario")).isZero();
        assertThat(count(ROLLBACK_DB, "usuario_rol")).isZero();
        assertThat(count(ROLLBACK_DB, "auditoria_identity")).isZero();
        assertThat(output.getAll()).contains("Bootstrap fallido por error inesperado").doesNotContain(PASSWORD);
    }

    // ── Utilidades ─────────────────────────────────────────────────────────────────────────────────────────

    /** Base con las concesiones de 01-init-databases.sql y migrada por identity_admin (sin superusuario). */
    private static void prepareDatabase(String database) throws Exception {
        superuserExecute("postgres_setup",
                "CREATE DATABASE " + database + " OWNER identity_admin",
                "REVOKE CONNECT ON DATABASE " + database + " FROM PUBLIC",
                "GRANT CONNECT ON DATABASE " + database + " TO identity_admin",
                "GRANT CONNECT ON DATABASE " + database + " TO identity_app");
        superuserExecute(database,
                "GRANT ALL PRIVILEGES ON DATABASE " + database + " TO identity_admin",
                "GRANT ALL PRIVILEGES ON SCHEMA public TO identity_admin",
                "GRANT USAGE ON SCHEMA public TO identity_app",
                "GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO identity_app",
                "GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO identity_app",
                "ALTER DEFAULT PRIVILEGES FOR ROLE identity_admin IN SCHEMA public "
                        + "GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO identity_app",
                "ALTER DEFAULT PRIVILEGES FOR ROLE identity_admin IN SCHEMA public "
                        + "GRANT USAGE, SELECT ON SEQUENCES TO identity_app");

        Flyway.configure()
                .dataSource(jdbcUrl(database), "identity_admin", ADMIN_ROLE_PASSWORD)
                .locations("classpath:db/migration")
                .baselineOnMigrate(false)
                .load()
                .migrate();
    }

    private Callable<Integer> commandExitCode(Map<String, Object> overrides) {
        return () -> {
            int[] code = new int[1];
            runCommand(CONCURRENCY_DB, overrides,
                    context -> code[0] = context.getBean(BootstrapAdminRunner.class).exitCode());
            return code[0];
        };
    }

    private static void awaitSessionsWaitingForLock(String database, int expected, Duration timeout)
            throws InterruptedException {
        JdbcTemplate su = superuserJdbc(database);
        Instant deadline = Instant.now().plus(timeout);
        long waiting = 0;
        while (Instant.now().isBefore(deadline)) {
            waiting = su.queryForObject(
                    "SELECT COUNT(*) FROM pg_stat_activity WHERE datname = ? AND usename = 'identity_app' "
                            + "AND wait_event_type = 'Lock'", Long.class, database);
            if (waiting >= expected) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Solo " + waiting + " de " + expected
                + " ejecuciones llegaron a esperar el bloqueo del rol ADMINISTRADOR");
    }

    private static boolean tablePrivilege(JdbcTemplate su, String table, String privilege) {
        return Boolean.TRUE.equals(su.queryForObject(
                "SELECT has_table_privilege('identity_app', ?, ?)", Boolean.class, table, privilege));
    }

    private static long count(String database, String table) {
        return superuserJdbc(database).queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    private static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/" + database;
    }

    /** Superusuario: solo para preparar roles/bases y para las aserciones, nunca para ejecutar el comando. */
    private static JdbcTemplate superuserJdbc(String database) {
        return new JdbcTemplate(new DriverManagerDataSource(
                jdbcUrl(database), postgres.getUsername(), postgres.getPassword()));
    }

    private static JdbcTemplate appJdbc(String database) {
        return new JdbcTemplate(new DriverManagerDataSource(jdbcUrl(database), "identity_app", APP_ROLE_PASSWORD));
    }

    private static void superuserExecute(String database, String... statements) {
        try (Connection connection = DriverManager.getConnection(
                jdbcUrl(database), postgres.getUsername(), postgres.getPassword());
             Statement stmt = connection.createStatement()) {
            for (String sql : statements) {
                stmt.execute(sql);
            }
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException("Error preparando " + database + ": " + e.getMessage(), e);
        }
    }

    /** Arranca IdentityServiceApplication con el perfil bootstrap-admin como identity_app, igual que el comando. */
    private static void runCommand(String database, Map<String, Object> overrides,
                                   Consumer<ConfigurableApplicationContext> assertions) {
        Map<String, Object> props = new HashMap<>();
        props.put("spring.datasource.url", jdbcUrl(database));
        props.put("spring.datasource.username", "identity_app");
        props.put("spring.datasource.password", APP_ROLE_PASSWORD);
        props.put("spring.datasource.driver-class-name", "org.postgresql.Driver");
        props.put("spring.jpa.hibernate.ddl-auto", "validate");
        props.put("spring.jpa.properties.hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect");
        props.put("app.bootstrap-admin.exit-on-completion", "false");
        props.put("app.bootstrap-admin.username", "Admin.Demo");
        props.put("app.bootstrap-admin.correo", "Admin.Demo@Ejemplo.invalid");
        props.put("app.bootstrap-admin.nombres", "  Administradora ");
        props.put("app.bootstrap-admin.apellidos", "De Demostración");
        props.put("app.bootstrap-admin.password-file", passwordFile.toString());
        props.putAll(overrides);

        // Argumentos de línea de comandos: precedencia sobre application.yml de pruebas (H2). Ninguno lleva la
        // contraseña de la cuenta, que solo viaja en el archivo de secreto. spring.flyway.enabled no se pasa:
        // lo desactiva el perfil bootstrap-admin.
        String[] args = props.entrySet().stream()
                .map(e -> "--" + e.getKey() + "=" + e.getValue())
                .toArray(String[]::new);

        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(IdentityServiceApplication.class)
                .profiles(BootstrapAdminService.PROFILE)
                .run(args)) {
            assertions.accept(context);
        }
    }
}
