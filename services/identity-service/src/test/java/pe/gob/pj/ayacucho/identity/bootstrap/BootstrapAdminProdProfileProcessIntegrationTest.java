package pe.gob.pj.ayacucho.identity.bootstrap;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.identity.IdentityServiceApplication;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Comando de bootstrap tal como se ejecutará en el despliegue: JVM propia con {@code System.exit} real,
 * {@code SPRING_PROFILES_ACTIVE=prod,bootstrap-admin}, configuración solo por variables de entorno y la contraseña de
 * {@code identity_app} leída por configtree desde un archivo de secreto.
 * <p>El entorno del proceso hijo se construye desde cero y NO contiene {@code JWT_RSA_PRIVATE_KEY_PEM}, variables de
 * Redis ni credenciales del migrador ({@code IDENTITY_DB_ADMIN_*}). La ruta de clases del hijo excluye
 * {@code test-classes}, de modo que se usan los {@code application*.yml} de producción y no los de pruebas.</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Bootstrap con prod,bootstrap-admin en proceso propio: sin PEM, Redis ni credenciales de migración")
class BootstrapAdminProdProfileProcessIntegrationTest {

    private static final String PASSWORD = "Clave-Prod-Bootstrap-Sintetica-77";
    private static final String ADMIN_ROLE_PASSWORD = "admin_test_pass";
    private static final String APP_ROLE_PASSWORD = "app_test_pass";
    private static final String DATABASE = "identity_bootstrap_prod";
    private static final String PEM_REQUIRED_MESSAGE = "obligatorio configurar una clave privada RSA";

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("postgres_setup")
            .withUsername("postgres")
            .withPassword("postgres_test_pass");

    @TempDir
    static Path workDir;

    private static Path configTreeDir;
    private static Path passwordFile;

    @BeforeAll
    static void setUp() throws Exception {
        // Secretos de la aplicación (configtree): el nombre del archivo es exactamente el del marcador.
        configTreeDir = Files.createDirectories(workDir.resolve("run-secrets"));
        Files.writeString(configTreeDir.resolve("IDENTITY_DB_PASSWORD"), APP_ROLE_PASSWORD + "\n");

        // Contraseña del administrador: fuera del directorio de configtree para que no se cargue como propiedad.
        Path bootstrapDir = Files.createDirectories(workDir.resolve("run-bootstrap"));
        passwordFile = bootstrapDir.resolve("admin_password");
        Files.writeString(passwordFile, PASSWORD + "\n");
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(passwordFile, PosixFilePermissions.fromString("r--------"));
        }

        superuserExecute("postgres_setup",
                "CREATE ROLE identity_admin WITH LOGIN PASSWORD '" + ADMIN_ROLE_PASSWORD + "' NOCREATEDB",
                "CREATE ROLE identity_app WITH LOGIN PASSWORD '" + APP_ROLE_PASSWORD + "' NOCREATEDB",
                "CREATE DATABASE " + DATABASE + " OWNER identity_admin",
                "REVOKE CONNECT ON DATABASE " + DATABASE + " FROM PUBLIC",
                "GRANT CONNECT ON DATABASE " + DATABASE + " TO identity_admin",
                "GRANT CONNECT ON DATABASE " + DATABASE + " TO identity_app");
        superuserExecute(DATABASE,
                "GRANT ALL PRIVILEGES ON SCHEMA public TO identity_admin",
                "GRANT USAGE ON SCHEMA public TO identity_app",
                "ALTER DEFAULT PRIVILEGES FOR ROLE identity_admin IN SCHEMA public "
                        + "GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO identity_app",
                "ALTER DEFAULT PRIVILEGES FOR ROLE identity_admin IN SCHEMA public "
                        + "GRANT USAGE, SELECT ON SEQUENCES TO identity_app");

        // Migración previa con el migrador, como en el despliegue (el comando no migra).
        Flyway.configure()
                .dataSource(jdbcUrl(), "identity_admin", ADMIN_ROLE_PASSWORD)
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @Test
    @Order(1)
    @DisplayName("Control: con inicialización inmediata el perfil prod exige la clave RSA (exit 1, sin administrador)")
    void eagerInitializationRequiresPem() throws Exception {
        ProcessResult result = runCommand("eager", "--spring.main.lazy-initialization=false");

        assertThat(result.exitCode()).as(result.output()).isEqualTo(1);
        assertThat(result.output()).contains(PEM_REQUIRED_MESSAGE).doesNotContain(PASSWORD);
        assertThat(count("usuario")).isZero();
        assertThat(count("auditoria_identity")).isZero();
    }

    @Test
    @Order(2)
    @DisplayName("Primera ejecución: exit 0, crea el administrador y la auditoría BOOTSTRAP sin usar la clave RSA")
    void firstRunExitsWithZero() throws Exception {
        ProcessResult result = runCommand("first");

        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(result.output())
                .contains("Bootstrap completado")
                .doesNotContain(PASSWORD)
                .doesNotContain(APP_ROLE_PASSWORD)
                .doesNotContain(PEM_REQUIRED_MESSAGE)
                .doesNotContain("RsaKeyProvider inicializado")
                .doesNotContain("Could not resolve placeholder")
                .doesNotContain("Tomcat started");

        JdbcTemplate su = superuserJdbc();
        Map<String, Object> user = su.queryForMap("SELECT id_usuario, username, correo, estado, password_hash FROM usuario");
        assertThat(user.get("username")).isEqualTo("admin.prod");
        assertThat(user.get("correo")).isEqualTo("admin.prod@ejemplo.invalid");
        assertThat(user.get("estado")).isEqualTo(true);
        assertThat((String) user.get("password_hash")).startsWith("$argon2id$").doesNotContain(PASSWORD);
        assertThat(su.queryForObject("SELECT r.nombre_rol FROM usuario_rol ur JOIN rol r ON r.id_rol = ur.id_rol",
                String.class)).isEqualTo("ADMINISTRADOR");

        Map<String, Object> audit = su.queryForMap(
                "SELECT nombre_usuario_operacion, operacion, entidad, id_entidad, detalles::text AS detalles "
                        + "FROM auditoria_identity");
        assertThat(audit.get("nombre_usuario_operacion")).isEqualTo("BOOTSTRAP");
        assertThat(audit.get("operacion")).isEqualTo("USUARIO_CREADO");
        assertThat(audit.get("entidad")).isEqualTo("usuario");
        assertThat(audit.get("id_entidad")).isEqualTo(user.get("id_usuario").toString());
        assertThat((String) audit.get("detalles")).contains("bootstrap-admin").doesNotContain(PASSWORD);
    }

    @Test
    @Order(3)
    @DisplayName("Segunda ejecución: exit 2 (ya existe un administrador activo) y no se crea nada más")
    void secondRunExitsWithTwo() throws Exception {
        ProcessResult result = runCommand("second");

        assertThat(result.exitCode()).as(result.output()).isEqualTo(2);
        assertThat(result.output()).contains("ADMIN_ALREADY_EXISTS").doesNotContain(PASSWORD);
        assertThat(count("usuario")).isEqualTo(1);
        assertThat(count("auditoria_identity")).isEqualTo(1);
    }

    // ── Utilidades ─────────────────────────────────────────────────────────────────────────────────────────

    private ProcessResult runCommand(String label, String... extraArgs) throws Exception {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", productionClasspath(),
                IdentityServiceApplication.class.getName()));
        command.addAll(Arrays.asList(extraArgs));

        Path log = workDir.resolve("bootstrap-" + label + ".log");
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        Map<String, String> env = builder.environment();
        Map<String, String> inherited = Map.copyOf(env);
        env.clear();
        for (String keep : List.of("PATH", "SYSTEMROOT", "SystemRoot", "TEMP", "TMP", "TMPDIR", "HOME", "USERPROFILE")) {
            if (inherited.containsKey(keep)) {
                env.put(keep, inherited.get(keep));
            }
        }
        env.put("SPRING_PROFILES_ACTIVE", "prod,bootstrap-admin");
        env.put("SPRING_CONFIG_IMPORT", "optional:configtree:" + configTreeDir.toString().replace('\\', '/') + "/");
        env.put("DB_HOST", postgres.getHost());
        env.put("DB_PORT", String.valueOf(postgres.getMappedPort(5432)));
        env.put("DB_NAME", DATABASE);
        env.put("IDENTITY_DB_USER", "identity_app");
        env.put("APP_BOOTSTRAPADMIN_USERNAME", "admin.prod");
        env.put("APP_BOOTSTRAPADMIN_CORREO", "admin.prod@ejemplo.invalid");
        env.put("APP_BOOTSTRAPADMIN_NOMBRES", "Administradora");
        env.put("APP_BOOTSTRAPADMIN_APELLIDOS", "De Producción");
        env.put("APP_BOOTSTRAPADMIN_PASSWORDFILE", passwordFile.toString());

        assertThat(env.keySet()).noneMatch(name -> name.startsWith("JWT_") || name.startsWith("REDIS_")
                || name.startsWith("IDENTITY_DB_ADMIN") || name.contains("PASSWORD") && !name.endsWith("PASSWORDFILE"));

        Process process = builder.start();
        if (!process.waitFor(180, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("El comando no terminó en 180 s:\n" + Files.readString(log, StandardCharsets.UTF_8));
        }
        return new ProcessResult(process.exitValue(), Files.readString(log, StandardCharsets.UTF_8));
    }

    /** Ruta de clases de pruebas sin los directorios test-classes: recursos y configuración de producción. */
    private static String productionClasspath() {
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        return Arrays.stream(classpath.split(File.pathSeparator))
                .filter(entry -> !entry.replace('\\', '/').endsWith("/test-classes"))
                .collect(Collectors.joining(File.pathSeparator));
    }

    private static long count(String table) {
        return superuserJdbc().queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    private static String jdbcUrl() {
        return jdbcUrl(DATABASE);
    }

    private static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/" + database;
    }

    private static JdbcTemplate superuserJdbc() {
        return new JdbcTemplate(new DriverManagerDataSource(jdbcUrl(), postgres.getUsername(), postgres.getPassword()));
    }

    private static void superuserExecute(String database, String... statements) throws IOException {
        try (Connection connection = DriverManager.getConnection(
                jdbcUrl(database), postgres.getUsername(), postgres.getPassword());
             Statement stmt = connection.createStatement()) {
            for (String sql : statements) {
                stmt.execute(sql);
            }
        } catch (java.sql.SQLException e) {
            throw new IOException("Error preparando " + database + ": " + e.getMessage(), e);
        }
    }

    private record ProcessResult(int exitCode, String output) {
    }
}
