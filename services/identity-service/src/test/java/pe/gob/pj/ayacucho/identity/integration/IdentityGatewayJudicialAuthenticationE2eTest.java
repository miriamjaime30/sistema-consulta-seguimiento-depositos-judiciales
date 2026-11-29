package pe.gob.pj.ayacucho.identity.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.repository.RolRepository;
import pe.gob.pj.ayacucho.identity.repository.UsuarioRepository;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba de integración real: login de Identity, validación JWT/JWKS en Gateway y Judicial,
 * y consulta PostgreSQL temporal para un beneficiario sin asociaciones.
 * Solo crea recursos Testcontainers y procesos Java hijos propios de esta prueba.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(IdentityGatewayJudicialAuthenticationE2eTest.JwksProbeConfiguration.class)
class IdentityGatewayJudicialAuthenticationE2eTest {

    private static final String ISSUER = "https://pj.ayacucho.gob.pe/identity";
    private static final String IDENTITY_DATABASE = "identity_auth_e2e";
    private static final String JUDICIAL_DATABASE = "judicial_auth_e2e";
    private static final String SYNTHETIC_DNI_MARKER = "TESTONLY";
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(5);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String INFRASTRUCTURE_PASSWORD = randomSecret();
    private static final String RABBIT_USER = "task60c_test";
    private static final String RABBIT_PASSWORD = randomSecret();
    private static final String JUDICIAL_RUNTIME_ROLE = "judicial_app";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
            .withDatabaseName(IDENTITY_DATABASE)
            .withUsername("identity_e2e_admin")
            .withPassword(INFRASTRUCTURE_PASSWORD);

    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @Container
    private static final GenericContainer<?> RABBITMQ = new GenericContainer<>(DockerImageName.parse("rabbitmq:3-alpine"))
            .withEnv("RABBITMQ_DEFAULT_USER", RABBIT_USER)
            .withEnv("RABBITMQ_DEFAULT_PASS", RABBIT_PASSWORD)
            .withExposedPorts(5672);

    private static final List<Process> CHILD_SERVICES = new ArrayList<>();
    private static final Object INFRASTRUCTURE_LOCK = new Object();
    private static boolean databasesPrepared;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(HTTP_TIMEOUT)
            .build();

    @LocalServerPort
    private int identityPort;

    @Autowired private ObjectMapper objectMapper;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private RolRepository rolRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwksRequestProbe jwksRequestProbe;
    @Autowired private PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void registerTemporaryInfrastructure(DynamicPropertyRegistry registry) {
        ensureTemporaryInfrastructure();

        registry.add("spring.datasource.url", () -> databaseUrl(IDENTITY_DATABASE));
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        // Flyway crea el esquema oficial y Hibernate usa el dialecto PostgreSQL real,
        // sin generar DDL desde Hibernate.
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        registry.add("spring.jpa.properties.hibernate.dialect", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.url", () -> databaseUrl(IDENTITY_DATABASE));
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
        registry.add("security.jwt.issuer", () -> ISSUER);
        registry.add("server.address", () -> "127.0.0.1");
        registry.add("logging.level.root", () -> "WARN");
    }

    @Test
    void loginRealValidaJwksYConsultaJudicialDevuelvePaginaVacia() throws Exception {
        String password = randomSecret();
        String username = "beneficiary-e2e-" + UUID.randomUUID().toString().substring(0, 12);
        String correo = username + "@example.test";
        UUID userId = crearUsuarioBeneficiario(username, correo, password);

        int judicialPort = iniciarJudicial(identityPort);
        crearBeneficiarioSinteticoVinculado(userId);

        int gatewayPort = iniciarGateway(judicialPort, identityPort);
        String baseGateway = "http://127.0.0.1:" + gatewayPort;

        HttpResponse<String> login = HTTP.send(HttpRequest.newBuilder()
                        .uri(URI.create("http://127.0.0.1:" + identityPort + "/api/v1/auth/login"))
                        .timeout(HTTP_TIMEOUT)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(
                                Map.of("username", username, "password", password))))
                        .build(), HttpResponse.BodyHandlers.ofString());

        String loginProblemType = objectMapper.readTree(login.body()).path("type").asText("no-problem-type");
        assertThat(login.statusCode()).as("Identity login problem type: %s", loginProblemType).isEqualTo(200);
        JsonNode loginJson = objectMapper.readTree(login.body());
        String accessToken = loginJson.path("accessToken").asText();
        assertThat(accessToken).isNotBlank();
        assertThat(loginJson.path("tokenType").asText()).isEqualTo("Bearer");

        int jwksRequestsBeforeProtectedCall = jwksRequestProbe.count();
        HttpResponse<String> protectedResponse = HTTP.send(HttpRequest.newBuilder()
                        .uri(URI.create(baseGateway + "/api/v1/mis-expedientes"))
                        .timeout(HTTP_TIMEOUT)
                        .header("Authorization", "Bearer " + accessToken)
                        .GET()
                        .build(), HttpResponse.BodyHandlers.ofString());

        assertThat(protectedResponse.statusCode()).isEqualTo(200);
        JsonNode page = objectMapper.readTree(protectedResponse.body());
        assertThat(page.path("totalElements").asLong()).isZero();
        assertThat(page.path("content").isArray()).isTrue();
        assertThat(page.path("content").size()).isZero();
        assertThat(jwksRequestProbe.count()).isGreaterThan(jwksRequestsBeforeProtectedCall);

        HttpResponse<String> noToken = HTTP.send(HttpRequest.newBuilder()
                        .uri(URI.create(baseGateway + "/api/v1/mis-expedientes"))
                        .timeout(HTTP_TIMEOUT)
                        .GET()
                        .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(noToken.statusCode()).isEqualTo(401);

        HttpResponse<String> invalidToken = HTTP.send(HttpRequest.newBuilder()
                        .uri(URI.create(baseGateway + "/api/v1/mis-expedientes"))
                        .timeout(HTTP_TIMEOUT)
                        .header("Authorization", "Bearer not-a-valid-jwt")
                        .GET()
                        .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(invalidToken.statusCode()).isEqualTo(401);
    }

    @AfterAll
    static void stopOnlyResourcesOwnedByThisTest() {
        for (int index = CHILD_SERVICES.size() - 1; index >= 0; index--) {
            stopProcess(CHILD_SERVICES.get(index));
        }
        CHILD_SERVICES.clear();
        stopContainer(RABBITMQ);
        stopContainer(REDIS);
        stopContainer(POSTGRES);
    }

    private UUID crearUsuarioBeneficiario(String username, String correo, String password) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            Rol beneficiaryRole = rolRepository.findByNombreRol("BENEFICIARIO")
                    .orElseThrow(() -> new IllegalStateException("La migración Identity no sembró el rol BENEFICIARIO"));
            Usuario user = new Usuario(
                    "DEMO",
                    "BENEFICIARIO E2E",
                    username,
                    correo,
                    passwordEncoder.encode(password));
            user.addRol(beneficiaryRole);
            return usuarioRepository.saveAndFlush(user).getIdUsuario();
        });
    }

    private static int iniciarJudicial(int identityPort) throws Exception {
        Path module = locateModule("judicial-service");
        Path jar = ensureExecutableJar(module, "judicial-service-0.1.0-SNAPSHOT.jar");
        int port = freeLoopbackPort();
        String identityJwks = "http://127.0.0.1:" + identityPort + "/.well-known/jwks.json";
        String jdbcUrl = databaseUrl(JUDICIAL_DATABASE);

        ProcessBuilder builder = javaProcess(jar, List.of(
                "--spring.profiles.active=postgres",
                "--server.address=127.0.0.1",
                "--server.port=" + port,
                "--spring.datasource.url=" + jdbcUrl,
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.flyway.url=" + jdbcUrl,
                "--spring.flyway.user=" + POSTGRES.getUsername(),
                "--spring.rabbitmq.host=" + RABBITMQ.getHost(),
                "--spring.rabbitmq.port=" + RABBITMQ.getMappedPort(5672),
                "--spring.rabbitmq.username=" + RABBIT_USER,
                "--security.jwt.issuer=" + ISSUER,
                "--security.jwt.jwks-uri=" + identityJwks,
                "--app.identity.base-url=http://127.0.0.1:" + identityPort,
                "--app.outbox.publisher.enabled=false",
                "--app.outbox.sweeper.enabled=false",
                "--logging.level.root=WARN",
                "--logging.level.pe.gob.pj.ayacucho.judicial=WARN"));
        builder.environment().put("SPRING_DATASOURCE_PASSWORD", POSTGRES.getPassword());
        builder.environment().put("SPRING_FLYWAY_PASSWORD", POSTGRES.getPassword());
        builder.environment().put("SPRING_RABBITMQ_PASSWORD", RABBIT_PASSWORD);

        Process process = builder.start();
        CHILD_SERVICES.add(process);
        awaitHealthy(process, port, "Judicial");
        return port;
    }

    private static int iniciarGateway(int judicialPort, int identityPort) throws Exception {
        Path module = locateModule("api-gateway");
        Path jar = ensureExecutableJar(module, "api-gateway-0.1.0-SNAPSHOT.jar");
        int port = freeLoopbackPort();
        String identityBase = "http://127.0.0.1:" + identityPort;
        ProcessBuilder builder = javaProcess(jar, List.of(
                "--spring.profiles.active=prod",
                "--server.address=127.0.0.1",
                "--server.port=" + port,
                "--IDENTITY_SERVICE_URL=" + identityBase,
                "--JUDICIAL_SERVICE_URL=http://127.0.0.1:" + judicialPort,
                "--JWKS_URI=" + identityBase + "/.well-known/jwks.json",
                "--JWT_ISSUER_URI=" + ISSUER,
                "--logging.level.root=WARN",
                "--logging.level.pe.gob.pj.ayacucho.gateway=WARN"));
        Process process = builder.start();
        CHILD_SERVICES.add(process);
        awaitHealthy(process, port, "API Gateway");
        return port;
    }

    private static ProcessBuilder javaProcess(Path jar, List<String> arguments) {
        Path java = Path.of(System.getProperty("java.home"), "bin",
                isWindows() ? "java.exe" : "java");
        List<String> command = new ArrayList<>();
        command.add(java.toString());
        command.add("-Xms128m");
        command.add("-Xmx512m");
        command.add("-jar");
        command.add(jar.toAbsolutePath().toString());
        command.addAll(arguments);
        return new ProcessBuilder(command)
                .directory(locateRepositoryRoot().toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD);
    }

    private static void awaitHealthy(Process process, int port, String serviceName) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        URI healthUri = URI.create("http://127.0.0.1:" + port + "/actuator/health");
        while (System.nanoTime() < deadline) {
            if (!process.isAlive()) {
                throw new IllegalStateException(serviceName + " finalizó antes de responder health");
            }
            try {
                HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(healthUri)
                                .timeout(Duration.ofSeconds(2))
                                .GET()
                                .build(), HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200
                        && "UP".equals(new ObjectMapper().readTree(response.body()).path("status").asText())) {
                    return;
                }
            } catch (Exception ignored) {
                // El proceso aún puede estar inicializando Spring y aplicando migraciones en PostgreSQL temporal.
            }
            Thread.sleep(250);
        }
        throw new IllegalStateException(serviceName + " no alcanzó health UP dentro del tiempo límite");
    }

    private static void crearBeneficiarioSinteticoVinculado(UUID userId) throws SQLException {
        try (Connection connection = DriverManager.getConnection(
                    databaseUrl(JUDICIAL_DATABASE), POSTGRES.getUsername(), POSTGRES.getPassword());
             PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO beneficiario (id_usuario, dni, nombres, apellidos) VALUES (?, ?, ?, ?)")) {
            statement.setObject(1, userId);
            statement.setString(2, SYNTHETIC_DNI_MARKER);
            statement.setString(3, "DEMO BENEFICIARIO");
            statement.setString(4, "FIXTURE E2E");
            statement.executeUpdate();
        }
    }

    private static void ensureTemporaryInfrastructure() {
        synchronized (INFRASTRUCTURE_LOCK) {
            try {
                if (!POSTGRES.isRunning()) POSTGRES.start();
                if (!REDIS.isRunning()) REDIS.start();
                if (!RABBITMQ.isRunning()) RABBITMQ.start();
                if (databasesPrepared) return;

                try (Connection connection = DriverManager.getConnection(
                            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                     Statement statement = connection.createStatement()) {
                    statement.execute("CREATE DATABASE " + JUDICIAL_DATABASE);
                    boolean runtimeRoleExists;
                    try (ResultSet role = statement.executeQuery(
                            "SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = '" + JUDICIAL_RUNTIME_ROLE + "'")) {
                        runtimeRoleExists = role.next();
                    }
                    if (!runtimeRoleExists) {
                        statement.execute("CREATE ROLE " + JUDICIAL_RUNTIME_ROLE + " NOLOGIN");
                    }
                }
                databasesPrepared = true;
            } catch (Exception failure) {
                stopContainer(RABBITMQ);
                stopContainer(REDIS);
                stopContainer(POSTGRES);
                throw new IllegalStateException("No se pudo preparar la infraestructura temporal E2E", failure);
            }
        }
    }

    private static void stopContainer(GenericContainer<?> container) {
        if (container.isRunning()) container.stop();
    }

    private static void stopContainer(PostgreSQLContainer<?> container) {
        if (container.isRunning()) container.stop();
    }

    private static String databaseUrl(String database) {
        String jdbcUrl = POSTGRES.getJdbcUrl();
        int databaseSeparator = jdbcUrl.lastIndexOf('/');
        if (databaseSeparator < 0) throw new IllegalStateException("URL JDBC temporal inválida");
        return jdbcUrl.substring(0, databaseSeparator + 1) + database;
    }

    private static void stopProcess(Process process) {
        if (process == null || !process.isAlive()) return;
        process.destroy();
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    private static Path locateModule(String moduleName) {
        Path root = locateRepositoryRoot();
        Path module = root.resolve("services").resolve(moduleName);
        if (!Files.isDirectory(module) || !Files.isRegularFile(module.resolve("pom.xml"))) {
            throw new IllegalStateException("No se encontró el módulo temporal " + moduleName);
        }
        return module;
    }

    private static Path locateRepositoryRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        for (int depth = 0; depth < 8 && current != null; depth++, current = current.getParent()) {
            if (Files.isDirectory(current.resolve("services"))
                    && Files.isDirectory(current.resolve(".git"))) {
                return current;
            }
        }
        throw new IllegalStateException("No se encontró la raíz del repositorio desde el directorio de ejecución");
    }

    private static Path ensureExecutableJar(Path module, String jarName) throws Exception {
        Path jar = module.resolve("target").resolve(jarName);
        long jarTimestamp = Files.exists(jar) ? Files.getLastModifiedTime(jar).toMillis() : -1;
        long newestSource = Math.max(newestTimestamp(module.resolve("src").resolve("main")),
                Files.getLastModifiedTime(module.resolve("pom.xml")).toMillis());
        if (jarTimestamp >= newestSource && jarTimestamp > 0) return jar;

        boolean windows = isWindows();
        Path wrapper = module.resolve(windows ? "mvnw.cmd" : "mvnw");
        List<String> command = windows
                ? List.of("cmd.exe", "/c", wrapper.toAbsolutePath().toString(), "-B", "-DskipTests", "package")
                : List.of(wrapper.toAbsolutePath().toString(), "-B", "-DskipTests", "package");
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(module.toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD);
        builder.environment().put("JAVA_HOME", System.getProperty("java.home"));
        Process build = builder.start();
        boolean completed = build.waitFor(5, TimeUnit.MINUTES);
        if (!completed) {
            build.destroyForcibly();
            throw new IllegalStateException("Empaquetado focalizado agotó el tiempo para " + module.getFileName());
        }
        if (build.exitValue() != 0 || !Files.isRegularFile(jar)) {
            throw new IllegalStateException("No se pudo empaquetar el JAR temporal de " + module.getFileName());
        }
        return jar;
    }

    private static long newestTimestamp(Path directory) throws IOException {
        if (!Files.exists(directory)) return 0;
        try (Stream<Path> paths = Files.walk(directory)) {
            return paths.filter(Files::isRegularFile)
                    .mapToLong(path -> {
                        try {
                            return Files.getLastModifiedTime(path).toMillis();
                        } catch (IOException ignored) {
                            return 0;
                        }
                    }).max().orElse(0);
        }
    }

    private static int freeLoopbackPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static String randomSecret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class JwksProbeConfiguration {
        @Bean
        JwksRequestProbe jwksRequestProbe() {
            return new JwksRequestProbe();
        }

        @Bean
        FilterRegistrationBean<Filter> jwksRequestCounter(JwksRequestProbe probe) {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>();
            registration.setFilter((ServletRequest request, ServletResponse response, FilterChain chain)
                    -> {
                if (request instanceof HttpServletRequest httpRequest
                        && "/.well-known/jwks.json".equals(httpRequest.getRequestURI())) {
                    probe.increment();
                }
                chain.doFilter(request, response);
            });
            registration.addUrlPatterns("/.well-known/jwks.json");
            registration.setOrder(Integer.MIN_VALUE);
            return registration;
        }
    }

    static class JwksRequestProbe {
        private final AtomicInteger requests = new AtomicInteger();
        int count() { return requests.get(); }
        void increment() { requests.incrementAndGet(); }
    }
}
