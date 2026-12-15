package pe.gob.pj.ayacucho.judicial.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.DesvincularUsuarioBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.audit.repository.AuditoriaJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.DepositoAltaDirectaHistoricaFixture;
import pe.gob.pj.ayacucho.judicial.deposit.dto.RegistrarDepositoRequest;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfManifest;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.ByteArrayInputStream;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.sql.Timestamp;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba de integración E2E real sin mocks de flujo:
 * Cliente HTTP real → API Gateway real (Spring Cloud Gateway / Netty) → judicial-service real (Tomcat) → PostgreSQL 16 (Testcontainers).
 * <p>
 * Utiliza un servidor HTTP embebido real para publicar el JWKS RS256 (sin MockWebServer ni @MockBean en JwtTokenValidator)
 * para validar criptográficamente el JWT en ambos hops (Gateway y judicial-service).
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("postgres")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("E2E Real: Cliente → API Gateway → judicial-service → PostgreSQL 16 (Consulta Autónoma Beneficiario)")
class MisConsultasBeneficiarioGatewayE2eIntegrationTest {

    private static final String ISSUER = "https://pj.ayacucho.gob.pe/identity";
    private static final String KEY_ID = "identity-2026-v1";
    private static final String CORRELATION_HEADER = "X-Correlation-Id";
    private static final Pattern UUID_PATTERN =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Pattern NETTY_PORT_PATTERN = Pattern.compile("Netty started on port (\\d+)");

    private static final UUID REGISTRADOR_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID VALIDADOR_1_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID VALIDADOR_2_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final AtomicInteger SEQ = new AtomicInteger(5000);

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_e2e_test")
            .withUsername("judicial_admin")
            .withPassword("judicial_admin_pass");

    private static RSAKey rsaJwk;
    private static JWSSigner signer;
    private static JWSSigner rogueSigner;
    private static HttpServer jwksServer;
    private static int jwksPort;

    private static final Object GATEWAY_LOCK = new Object();
    private static Process gatewayProcess;
    private static int gatewayPort = -1;
    private static final StringBuilder gatewayLogs = new StringBuilder();

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @LocalServerPort
    private int judicialPort;

    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ExpedienteRepository expedienteRepository;
    @Autowired private BeneficiarioRepository beneficiarioRepository;
    @Autowired private BeneficiarioExpedienteRepository asociacionRepository;
    @Autowired private DepositoJudicialRepository depositoRepository;
    @Autowired private DepositoVersionRepository versionRepository;
    @Autowired private HistorialDepositoRepository historialRepository;
    @Autowired private AuditoriaJudicialRepository auditoriaRepository;

    private String tokenRegistrador;
    private String tokenValidador1;
    private String tokenValidador2;

    @BeforeAll
    static void startJwksHttpServer() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();
        rsaJwk = new RSAKey.Builder((RSAPublicKey) kp.getPublic())
                .privateKey((RSAPrivateKey) kp.getPrivate())
                .keyID(KEY_ID)
                .build();
        signer = new RSASSASigner(rsaJwk);

        KeyPair rogueKp = kpg.generateKeyPair();
        rogueSigner = new RSASSASigner((RSAPrivateKey) rogueKp.getPrivate());

        String jwkSetJson = new ObjectMapper().writeValueAsString(new JWKSet(rsaJwk.toPublicJWK()).toJSONObject());
        byte[] payload = jwkSetJson.getBytes(StandardCharsets.UTF_8);

        jwksServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        jwksServer.createContext("/.well-known/jwks.json", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(payload);
            }
        });
        jwksServer.setExecutor(Executors.newSingleThreadExecutor());
        jwksServer.start();
        jwksPort = jwksServer.getAddress().getPort();

        Runtime.getRuntime().addShutdownHook(new Thread(MisConsultasBeneficiarioGatewayE2eIntegrationTest::stopInfra));
    }

    @AfterAll
    static void stopInfra() {
        synchronized (GATEWAY_LOCK) {
            if (gatewayProcess != null) {
                gatewayProcess.destroyForcibly();
                try {
                    gatewayProcess.waitFor(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                gatewayProcess = null;
                gatewayPort = -1;
            }
        }
        if (jwksServer != null) {
            jwksServer.stop(0);
            jwksServer = null;
        }
    }

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        if (!postgres.isRunning()) {
            postgres.start();
        }
        createReportRuntimeRoleForMigrations();
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
        registry.add("security.jwt.issuer", () -> ISSUER);
        registry.add("security.jwt.jwks-uri", () -> "http://127.0.0.1:" + jwksPort + "/.well-known/jwks.json");
        registry.add("app.outbox.publisher.enabled", () -> "false");
        registry.add("app.outbox.sweeper.enabled", () -> "false");
    }

    private static void createReportRuntimeRoleForMigrations() {
        try (Connection connection = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE ROLE judicial_app NOLOGIN");
        } catch (SQLException failure) {
            throw new IllegalStateException("No se pudo preparar judicial_app para Flyway V13", failure);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        ensureGatewayStarted();
        tokenRegistrador = issueJwt(REGISTRADOR_ID, "jperez.e2e",
                List.of("PERSONAL_JUDICIAL"),
                List.of("DEPOSITO_REGISTRAR", "EXPEDIENTE_CONSULTAR", "ASOCIACION_CONSULTAR", "BENEFICIARIO_VINCULAR_USUARIO"));
        tokenValidador1 = issueJwt(VALIDADOR_1_ID, "mvalidador1.e2e",
                List.of("PERSONAL_VALIDADOR"),
                List.of("DEPOSITO_VALIDAR", "ASOCIACION_REVOCAR_VALIDAR", "EXPEDIENTE_CONSULTAR"));
        tokenValidador2 = issueJwt(VALIDADOR_2_ID, "mvalidador2.e2e",
                List.of("PERSONAL_VALIDADOR"),
                List.of("DEPOSITO_VALIDAR", "ASOCIACION_REVOCAR_VALIDAR", "EXPEDIENTE_CONSULTAR"));
    }

    private void ensureGatewayStarted() throws Exception {
        synchronized (GATEWAY_LOCK) {
            if (gatewayProcess != null && gatewayProcess.isAlive() && gatewayPort > 0) {
                return;
            }
            Path gatewayDir = locateGatewayModuleDir();
            Path gatewayJar = ensureGatewayJarBuilt(gatewayDir);
            boolean isWindows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
            String javaBin = Path.of(System.getProperty("java.home"), "bin", isWindows ? "java.exe" : "java").toString();

            ProcessBuilder pb = new ProcessBuilder(
                    javaBin,
                    "-Xms128m",
                    "-Xmx384m",
                    "-jar",
                    gatewayJar.toAbsolutePath().toString(),
                    "--server.port=0",
                    "--JUDICIAL_SERVICE_URL=http://127.0.0.1:" + judicialPort,
                    "--IDENTITY_SERVICE_URL=http://127.0.0.1:" + jwksPort,
                    "--REPORTS_SERVICE_URL=http://127.0.0.1:65535",
                    "--JWKS_URI=http://127.0.0.1:" + jwksPort + "/.well-known/jwks.json",
                    "--JWT_ISSUER_URI=" + ISSUER,
                    "--CORS_ALLOWED_ORIGINS=http://localhost:3000,http://localhost:5173"
            );
            pb.directory(gatewayDir.toFile());
            pb.redirectErrorStream(true);
            gatewayProcess = pb.start();

            AtomicInteger parsedPort = new AtomicInteger(-1);
            CountDownLatch portLatch = new CountDownLatch(1);
            Thread logReader = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(gatewayProcess.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        synchronized (gatewayLogs) {
                            gatewayLogs.append(line).append('\n');
                        }
                        Matcher m = NETTY_PORT_PATTERN.matcher(line);
                        if (m.find()) {
                            parsedPort.set(Integer.parseInt(m.group(1)));
                            portLatch.countDown();
                        }
                    }
                } catch (IOException ignored) {
                }
            }, "gateway-e2e-log-reader");
            logReader.setDaemon(true);
            logReader.start();

            boolean started = portLatch.await(40, TimeUnit.SECONDS);
            if (!started || parsedPort.get() <= 0 || !gatewayProcess.isAlive()) {
                throw new IllegalStateException("No se pudo iniciar API Gateway real para E2E. Logs:\n" + gatewayLogs);
            }
            gatewayPort = parsedPort.get();
            waitForGatewayHealth();
        }
    }

    private void waitForGatewayHealth() throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            try {
                HttpResponse<String> health = HTTP.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + gatewayPort + "/actuator/health"))
                                .timeout(Duration.ofSeconds(2))
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                if (health.statusCode() == 200 && health.body().contains("UP")) {
                    return;
                }
            } catch (IOException ignored) {
            }
            Thread.sleep(150);
        }
        throw new IllegalStateException("API Gateway no respondió /actuator/health=UP. Logs:\n" + gatewayLogs);
    }

    private static Path locateGatewayModuleDir() {
        Path current = Path.of("").toAbsolutePath().normalize();
        for (int i = 0; i < 6 && current != null; i++) {
            Path direct = current.resolve("services").resolve("api-gateway");
            if (Files.isDirectory(direct) && Files.exists(direct.resolve("pom.xml"))) {
                return direct;
            }
            if (current.getFileName() != null
                    && "judicial-service".equals(current.getFileName().toString())
                    && current.getParent() != null) {
                Path sibling = current.getParent().resolve("api-gateway");
                if (Files.isDirectory(sibling) && Files.exists(sibling.resolve("pom.xml"))) {
                    return sibling;
                }
            }
            current = current.getParent();
        }
        throw new IllegalStateException("No se encontró el directorio del módulo services/api-gateway desde " + Path.of("").toAbsolutePath());
    }

    private static Path ensureGatewayJarBuilt(Path gatewayDir) throws Exception {
        Path jar = gatewayDir.resolve("target").resolve("api-gateway-0.1.0-SNAPSHOT.jar");
        long jarMtime = Files.exists(jar) ? Files.getLastModifiedTime(jar).toMillis() : -1L;
        long newestSrc = Math.max(
                newestMtime(gatewayDir.resolve("src").resolve("main")),
                Files.getLastModifiedTime(gatewayDir.resolve("pom.xml")).toMillis());
        if (jarMtime >= newestSrc && jarMtime > 0) {
            return jar;
        }
        boolean isWindows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        Path wrapper = gatewayDir.resolve(isWindows ? "mvnw.cmd" : "mvnw");
        List<String> cmd = isWindows
                ? List.of("cmd.exe", "/c", wrapper.toAbsolutePath().toString(), "-B", "-DskipTests", "package")
                : List.of(wrapper.toAbsolutePath().toString(), "-B", "-DskipTests", "package");
        Process build = new ProcessBuilder(cmd)
                .directory(gatewayDir.toFile())
                .redirectErrorStream(true)
                .start();
        String output = new String(build.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = build.waitFor();
        if (exit != 0 || !Files.exists(jar)) {
            throw new IllegalStateException("Falló empaquetado de api-gateway (exit=" + exit + "):\n" + output);
        }
        return jar;
    }

    private static long newestMtime(Path root) throws IOException {
        if (!Files.exists(root)) {
            return 0L;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .mapToLong(p -> {
                        try {
                            return Files.getLastModifiedTime(p).toMillis();
                        } catch (IOException ex) {
                            return 0L;
                        }
                    })
                    .max()
                    .orElse(0L);
        }
    }

    private static String issueJwt(UUID sub, String username, List<String> roles, List<String> authorities) throws Exception {
        return issueJwtWithOptions(sub, username, roles, authorities, Instant.now().plusSeconds(900), signer);
    }

    private static String issueJwtWithOptions(
            UUID sub,
            String username,
            List<String> roles,
            List<String> authorities,
            Instant expiration,
            JWSSigner jwsSigner) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(sub.toString())
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(now.minusSeconds(5)))
                .notBeforeTime(Date.from(now.minusSeconds(5)))
                .expirationTime(Date.from(expiration))
                .claim("username", username)
                .claim("roles", roles)
                .claim("authorities", authorities)
                .build();
        SignedJWT signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID).build(), claims);
        signed.sign(jwsSigner);
        return signed.serialize();
    }

    private HttpResponse<String> gatewayGet(String pathAndQuery, String bearerToken, Map<String, String> extraHeaders) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + gatewayPort + pathAndQuery))
                .timeout(Duration.ofSeconds(10))
                .GET();
        if (bearerToken != null) {
            builder.header("Authorization", "Bearer " + bearerToken);
        }
        if (extraHeaders != null) {
            extraHeaders.forEach(builder::header);
        }
        return HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<byte[]> gatewayGetBytes(String pathAndQuery, String bearerToken) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + gatewayPort + pathAndQuery))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + bearerToken)
                .GET()
                .build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String pdfText(byte[] bytes) throws Exception {
        PdfReader reader = new PdfReader(new ByteArrayInputStream(bytes));
        try {
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            StringBuilder text = new StringBuilder();
            for (int page = 1; page <= reader.getNumberOfPages(); page++) {
                text.append(extractor.getTextFromPage(page)).append('\n');
            }
            return text.toString();
        } finally {
            reader.close();
        }
    }

    private HttpResponse<String> gatewayPost(String path, String bearerToken, String jsonBody) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + gatewayPort + path))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody != null ? jsonBody : "", StandardCharsets.UTF_8));
        if (bearerToken != null) {
            builder.header("Authorization", "Bearer " + bearerToken);
        }
        return HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private Beneficiario crearBeneficiario(UUID idUsuario, String nombres) {
        int s = SEQ.incrementAndGet();
        return beneficiarioRepository.saveAndFlush(Beneficiario.builder()
                .idUsuario(idUsuario)
                .dni("TST" + String.format("%05d", s))
                .nombres(nombres)
                .apellidos("Ayacucho")
                .build());
    }

    private Expediente crearExpediente(int anio, String materia) {
        int s = SEQ.incrementAndGet();
        return expedienteRepository.saveAndFlush(Expediente.builder()
                .numeroExpediente(String.format("%05d-%d-0-AYAC-JR-FA-01", s, anio))
                .anio(anio)
                .codigoDistritoJudicial("AYAC")
                .tipoOrgano("JR")
                .especialidad("FA")
                .numeroJuzgado("01")
                .estado("EN_TRAMITE")
                .materia(materia)
                .juez("Dr. Ramos")
                .secretario("Sec. Soto")
                .build());
    }

    private void asociarActivo(Beneficiario b, Expediente e) {
        Instant ahora = Instant.now();
        asociacionRepository.saveAndFlush(BeneficiarioExpediente.builder()
                .beneficiario(b)
                .expediente(e)
                .relacionExpediente("DEMANDANTE")
                .fechaAsociacion(ahora.minus(2, ChronoUnit.DAYS))
                .fechaInicio(ahora.minus(1, ChronoUnit.DAYS))
                .fechaFin(null)
                .estadoAsociacion(EstadoAsociacion.ACTIVO)
                .autorizado(true)
                .motivoDesvinculacion("Motivo reservado interno")
                .observacion("Observación reservada interna")
                .idUsuarioRegistra(REGISTRADOR_ID)
                .build());
    }

    private long aprobarAltaDepositoViaGateway(
            Long idExpediente,
            Long idBeneficiario,
            String numeroDeposito,
            BigDecimal monto,
            String organo,
            String motivo) throws Exception {
        String benefLine = idBeneficiario != null ? "\"idBeneficiario\": " + idBeneficiario + "," : "";
        String altaJson = """
                {
                  "idExpediente": %d,
                  %s
                  "numeroDeposito": "%s",
                  "depositante": "Consignante Real E2E",
                  "moneda": "PEN",
                  "monto": %s,
                  "fechaEmision": "2026-11-20T10:00:00Z",
                  "organoJurisdiccional": "%s",
                  "secretario": "Sec. Soto",
                  "demandante": "Beneficiario Titular",
                  "demandado": "Demandado Uno",
                  "motivoDeposito": "%s"
                }
                """.formatted(idExpediente, benefLine, numeroDeposito, monto.toPlainString(), organo, motivo);

        HttpResponse<String> regRes = gatewayPost(
                "/api/v1/solicitudes-cambio",
                tokenRegistrador,
                objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                        null, idExpediente, TipoCambio.ALTA_DEPOSITO, null, altaJson, null)));
        assertThat(regRes.statusCode()).isEqualTo(201);
        long idSol = objectMapper.readTree(regRes.body()).get("idSolicitudCambio").asLong();

        HttpResponse<String> aprRes = gatewayPost(
                "/api/v1/solicitudes-cambio/" + idSol + "/aprobar",
                tokenValidador1,
                null);
        assertThat(aprRes.statusCode()).isEqualTo(200);
        return objectMapper.readTree(aprRes.body()).get("idDeposito").asLong();
    }

    @Test
    @Order(1)
    @DisplayName("1. E2E Gateway→Judicial→PG16: 5 endpoints vigentes, sin vínculo, RBAC, co-beneficiario, NULL y sin aprobación")
    void recorridoRealCincoEndpoints_seguridadAislamientoYPersistenciaPg16() throws Exception {
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        UUID uUnlinked = UUID.randomUUID();

        String tokenB1 = issueJwt(u1, "b1.e2e", List.of("BENEFICIARIO"),
                List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR", "BENEFICIARIO_DEPOSITO_CONSULTAR"));
        String tokenB2 = issueJwt(u2, "b2.e2e", List.of("BENEFICIARIO"),
                List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR", "BENEFICIARIO_DEPOSITO_CONSULTAR"));
        String tokenUnlinked = issueJwt(uUnlinked, "unlinked.e2e", List.of("BENEFICIARIO"),
                List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR", "BENEFICIARIO_DEPOSITO_CONSULTAR"));
        String tokenBenefSinPermisos = issueJwt(u1, "b1.noperm", List.of("BENEFICIARIO"), List.of());
        String tokenStaffConPermBenefSinRol = issueJwt(REGISTRADOR_ID, "hybrid.e2e", List.of("PERSONAL_JUDICIAL"),
                List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR", "BENEFICIARIO_DEPOSITO_CONSULTAR"));
        String tokenExpirado = issueJwtWithOptions(u1, "b1.exp", List.of("BENEFICIARIO"),
                List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR", "BENEFICIARIO_DEPOSITO_CONSULTAR"),
                Instant.now().minusSeconds(120), signer);
        String tokenFirmaInvalida = issueJwtWithOptions(u1, "b1.rogue", List.of("BENEFICIARIO"),
                List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR", "BENEFICIARIO_DEPOSITO_CONSULTAR"),
                Instant.now().plusSeconds(900), rogueSigner);

        Beneficiario b1 = crearBeneficiario(u1, "Rosa E2E");
        Beneficiario b2 = crearBeneficiario(u2, "Carlos E2E");
        Expediente expCompartido = crearExpediente(2026, "ALIMENTOS");
        Expediente expSoloB2 = crearExpediente(2025, "CIVIL");

        asociarActivo(b1, expCompartido);
        asociarActivo(b2, expCompartido);
        asociarActivo(b2, expSoloB2);

        long depB1 = aprobarAltaDepositoViaGateway(expCompartido.getIdExpediente(), b1.getIdBeneficiario(),
                "E2E-B1-001", new BigDecimal("1500.00"), "1er Juzgado Ayacucho", "Alimentos B1");
        long depB2 = aprobarAltaDepositoViaGateway(expCompartido.getIdExpediente(), b2.getIdBeneficiario(),
                "E2E-B2-002", new BigDecimal("2600.00"), "1er Juzgado Ayacucho", "Alimentos B2");
        long depSinBenef = aprobarAltaDepositoViaGateway(expCompartido.getIdExpediente(), null,
                "E2E-NULL-003", new BigDecimal("850.00"), "1er Juzgado Ayacucho", "Sin beneficiario");

        // TASK-77F: el alta directa vía Gateway está retirada -> 410 sin persistir depósito
        RegistrarDepositoRequest altaDirecta = new RegistrarDepositoRequest(
                expCompartido.getIdExpediente(), b1.getIdBeneficiario(),
                "E2E-MANUAL-004", "Depositante Manual", "PEN", new BigDecimal("700.00"),
                Instant.now().minus(1, ChronoUnit.DAYS), "1er Juzgado Ayacucho",
                "Sec. Soto", "Rosa E2E", "Demandado Uno", "No validado");
        HttpResponse<String> manualRes = gatewayPost(
                "/api/v1/depositos", tokenRegistrador, objectMapper.writeValueAsString(altaDirecta));
        assertThat(manualRes.statusCode()).isEqualTo(410);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_judicial WHERE numero_deposito = ?", Integer.class, "E2E-MANUAL-004"))
                .isZero();

        // Depósito histórico de alta directa (anterior a TASK-77F) + timestamp manual en BD sin origen acreditado
        long depManualSinValidar = DepositoAltaDirectaHistoricaFixture.crear(
                new DepositoAltaDirectaHistoricaFixture.Repositorios(
                        expedienteRepository, beneficiarioRepository, depositoRepository,
                        versionRepository, historialRepository, auditoriaRepository),
                altaDirecta, REGISTRADOR_ID).getIdDeposito();
        jdbcTemplate.update("UPDATE deposito_judicial SET fecha_ultima_verificacion = ? WHERE id_deposito = ?",
                Timestamp.from(Instant.now()), depManualSinValidar);

        // Verificar contenido real en PostgreSQL 16 antes de consultar vía Gateway
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM beneficiario WHERE id_usuario = ?", Integer.class, uUnlinked)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM solicitud_cambio WHERE id_deposito = ?", Integer.class, depManualSinValidar)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_version WHERE id_deposito = ? AND es_vigente = TRUE", Integer.class, depB1)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT id_beneficiario FROM deposito_judicial WHERE id_deposito = ?", Long.class, depB2)).isEqualTo(b2.getIdBeneficiario());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT id_beneficiario FROM deposito_judicial WHERE id_deposito = ?", Long.class, depSinBenef)).isNull();

        List<String> fiveEndpoints = List.of(
                "/api/v1/mis-expedientes",
                "/api/v1/mis-expedientes/" + expCompartido.getIdExpediente(),
                "/api/v1/mis-depositos",
                "/api/v1/mis-depositos/" + depB1,
                "/api/v1/mis-depositos/" + depB1 + "/historial",
                "/api/v1/mis-depositos/reporte-pdf",
                "/api/v1/mis-expedientes/" + expCompartido.getIdExpediente() + "/reporte-pdf"
        );

        // A. Sin token, expirado o firma inválida -> 401 RFC 7807 desde Gateway
        for (String uri : fiveEndpoints) {
            HttpResponse<String> noAuth = gatewayGet(uri, null, Map.of());
            assertThat(noAuth.statusCode()).isEqualTo(401);
            assertThat(noAuth.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
            assertThat(noAuth.headers().firstValue(CORRELATION_HEADER).orElse(""))
                    .matches(UUID_PATTERN);
        }
        assertThat(gatewayGet("/api/v1/mis-expedientes", tokenExpirado, Map.of()).statusCode()).isEqualTo(401);
        assertThat(gatewayGet("/api/v1/mis-expedientes", tokenFirmaInvalida, Map.of()).statusCode()).isEqualTo(401);

        // B. Usuario sin vínculo, rol interno o sin permiso -> 403 RFC 7807 propagado desde judicial-service por Gateway
        for (String invalidToken : List.of(tokenUnlinked, tokenRegistrador, tokenBenefSinPermisos, tokenStaffConPermBenefSinRol)) {
            for (String uri : fiveEndpoints) {
                HttpResponse<String> forbidden = gatewayGet(uri, invalidToken, Map.of(CORRELATION_HEADER, "e2e-trace-403-check"));
                assertThat(forbidden.statusCode()).isEqualTo(403);
                assertThat(forbidden.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
                assertThat(forbidden.headers().firstValue(CORRELATION_HEADER).orElse("")).isEqualTo("e2e-trace-403-check");
            }
        }

        // C. B1 consulta los 5 endpoints vigentes a través del API Gateway real con headers falsificados + query params manipulados
        Map<String, String> spoofedHeaders = Map.of(
                "X-User-Id", u2.toString(),
                "X-Roles", "ADMINISTRADOR",
                "X-Authorities", "DEPOSITO_VALIDAR,EXPEDIENTE_CONSULTAR",
                "X-Forwarded-User", "admin.fake",
                "X-Diagnostic-Key", "spoofed",
                CORRELATION_HEADER, "e2e-b1-portal-001"
        );

        // 1) GET /api/v1/mis-expedientes
        HttpResponse<String> misExpList = gatewayGet(
                "/api/v1/mis-expedientes?idBeneficiario=" + b2.getIdBeneficiario() + "&dni=DNI-TEST-QUERY-001",
                tokenB1, spoofedHeaders);
        assertThat(misExpList.statusCode()).isEqualTo(200);
        assertThat(misExpList.headers().firstValue(CORRELATION_HEADER).orElse("")).isEqualTo("e2e-b1-portal-001");
        JsonNode misExpJson = objectMapper.readTree(misExpList.body());
        assertThat(misExpJson.get("totalElements").asLong()).isEqualTo(1L);
        assertThat(misExpJson.get("content").get(0).get("idExpediente").asLong()).isEqualTo(expCompartido.getIdExpediente());
        assertThat(misExpList.body())
                .doesNotContain("Motivo reservado interno")
                .doesNotContain("Observación reservada interna")
                .doesNotContain(REGISTRADOR_ID.toString());

        // 2) GET /api/v1/mis-expedientes/{id} (propio 200, ajeno 404 uniforme)
        HttpResponse<String> misExpDet = gatewayGet(
                "/api/v1/mis-expedientes/" + expCompartido.getIdExpediente(), tokenB1, spoofedHeaders);
        assertThat(misExpDet.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(misExpDet.body()).get("numeroExpediente").asText())
                .isEqualTo(expCompartido.getNumeroExpediente());

        HttpResponse<String> expAjeno = gatewayGet(
                "/api/v1/mis-expedientes/" + expSoloB2.getIdExpediente(), tokenB1, spoofedHeaders);
        assertThat(expAjeno.statusCode()).isEqualTo(404);
        assertThat(expAjeno.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(expAjeno.headers().firstValue(CORRELATION_HEADER).orElse("")).isEqualTo("e2e-b1-portal-001");

        // Los dos endpoints PDF usan JWT real y el alcance de beneficiario autenticado.
        HttpResponse<byte[]> pdfB1 = gatewayGetBytes("/api/v1/mis-depositos/reporte-pdf", tokenB1);
        assertThat(pdfB1.statusCode()).isEqualTo(200);
        assertThat(pdfB1.headers().firstValue("Content-Type").orElse("")).startsWith("application/pdf");
        assertThat(pdfB1.headers().firstValue("X-Report-SHA256").orElse("")).matches("[0-9a-f]{64}");
        assertThat(pdfB1.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        String textoB1 = pdfText(pdfB1.body());
        assertThat(textoB1).contains("E2E-B1-001", "Rosa E2E", ReportePdfManifest.MARCA_AGUA)
                .doesNotContain("E2E-B2-002", "Carlos E2E", "E2E-NULL-003", "E2E-MANUAL-004");

        HttpResponse<byte[]> pdfExpB1 = gatewayGetBytes(
                "/api/v1/mis-expedientes/" + expCompartido.getIdExpediente() + "/reporte-pdf", tokenB1);
        assertThat(pdfExpB1.statusCode()).isEqualTo(200);
        assertThat(pdfText(pdfExpB1.body())).contains("E2E-B1-001").doesNotContain("E2E-B2-002");
        HttpResponse<String> pdfExpAjenoB1 = gatewayGet(
                "/api/v1/mis-expedientes/" + expSoloB2.getIdExpediente() + "/reporte-pdf", tokenB1, Map.of());
        assertThat(pdfExpAjenoB1.statusCode()).isEqualTo(404);
        assertThat(pdfExpAjenoB1.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");

        // 3) GET /api/v1/mis-depositos (solo depB1; ?idExpediente=ajeno vacío; filtros estado)
        HttpResponse<String> misDepList = gatewayGet(
                "/api/v1/mis-depositos?idBeneficiario=" + b2.getIdBeneficiario(), tokenB1, spoofedHeaders);
        assertThat(misDepList.statusCode()).isEqualTo(200);
        JsonNode misDepJson = objectMapper.readTree(misDepList.body());
        assertThat(misDepJson.get("totalElements").asLong()).isEqualTo(1L);
        assertThat(misDepJson.get("content").get(0).get("idDeposito").asLong()).isEqualTo(depB1);
        assertThat(misDepJson.get("content").get(0).get("verificado").asBoolean()).isFalse();
        assertThat(misDepJson.get("content").get(0).hasNonNull("fechaUltimaVerificacion")).isFalse();

        HttpResponse<String> misDepAjenoExp = gatewayGet(
                "/api/v1/mis-depositos?idExpediente=" + expSoloB2.getIdExpediente(), tokenB1, Map.of());
        assertThat(misDepAjenoExp.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(misDepAjenoExp.body()).get("totalElements").asLong()).isZero();

        HttpResponse<String> misDepEstadoPend = gatewayGet(
                "/api/v1/mis-depositos?estado=PENDIENTE_PROVEIDO", tokenB1, Map.of());
        assertThat(misDepEstadoPend.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(misDepEstadoPend.body()).get("totalElements").asLong()).isEqualTo(1L);

        HttpResponse<String> misDepEstadoCobrado = gatewayGet(
                "/api/v1/mis-depositos?estado=DISPONIBLE_COBRO", tokenB1, Map.of());
        assertThat(misDepEstadoCobrado.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(misDepEstadoCobrado.body()).get("totalElements").asLong()).isZero();

        // 4) GET /api/v1/mis-depositos/{id} y 5) GET /api/v1/mis-depositos/{id}/historial
        HttpResponse<String> misDepDet = gatewayGet("/api/v1/mis-depositos/" + depB1, tokenB1, spoofedHeaders);
        assertThat(misDepDet.statusCode()).isEqualTo(200);
        JsonNode detJson = objectMapper.readTree(misDepDet.body());
        assertThat(detJson.get("numeroDeposito").asText()).isEqualTo("E2E-B1-001");
        assertThat(detJson.get("verificado").asBoolean()).isFalse();
        assertThat(detJson.hasNonNull("fechaUltimaVerificacion")).isFalse();

        HttpResponse<String> misDepHist = gatewayGet("/api/v1/mis-depositos/" + depB1 + "/historial", tokenB1, spoofedHeaders);
        assertThat(misDepHist.statusCode()).isEqualTo(200);
        JsonNode histJson = objectMapper.readTree(misDepHist.body());
        assertThat(histJson.isArray()).isTrue();
        assertThat(histJson).hasSize(1);
        assertThat(histJson.get(0).get("estadoNuevo").asText()).isEqualTo("PENDIENTE_PROVEIDO");
        assertThat(misDepHist.body())
                .doesNotContain("idUsuario")
                .doesNotContain("idSolicitudCambio")
                .doesNotContain(VALIDADOR_1_ID.toString());

        // Depósito ajeno del mismo expediente, depósito sin beneficiario y depósito manual sin aprobación -> 404 uniforme
        for (long forbiddenId : List.of(depB2, depSinBenef, depManualSinValidar)) {
            assertThat(gatewayGet("/api/v1/mis-depositos/" + forbiddenId, tokenB1, Map.of()).statusCode()).isEqualTo(404);
            assertThat(gatewayGet("/api/v1/mis-depositos/" + forbiddenId + "/historial", tokenB1, Map.of()).statusCode()).isEqualTo(404);
        }

        // B2 ve exclusivamente su propio expediente y su depósito depB2 (nunca depB1 ni manuales)
        JsonNode b2Deps = objectMapper.readTree(gatewayGet("/api/v1/mis-depositos", tokenB2, Map.of()).body());
        assertThat(b2Deps.get("totalElements").asLong()).isEqualTo(1L);
        assertThat(b2Deps.get("content").get(0).get("idDeposito").asLong()).isEqualTo(depB2);
        assertThat(gatewayGet("/api/v1/mis-depositos/" + depB1, tokenB2, Map.of()).statusCode()).isEqualTo(404);

        HttpResponse<byte[]> pdfB2 = gatewayGetBytes("/api/v1/mis-depositos/reporte-pdf", tokenB2);
        assertThat(pdfB2.statusCode()).isEqualTo(200);
        assertThat(pdfText(pdfB2.body())).contains("E2E-B2-002", "Carlos E2E")
                .doesNotContain("E2E-B1-001", "Rosa E2E", "E2E-NULL-003", "E2E-MANUAL-004");

        assertThat(gatewayGetBytes("/api/v1/mis-expedientes/" + expCompartido.getIdExpediente() + "/reporte-pdf", tokenB2).statusCode())
                .isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_reporte_descarga WHERE id_usuario = ? AND resultado = 'EXITOSO'",
                Integer.class, u1)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_reporte_descarga WHERE id_usuario = ? AND resultado = 'EXITOSO'",
                Integer.class, u2)).isEqualTo(2);

        // Revocar asociación del beneficiario B1 en PostgreSQL 16: deja de acceder al expediente y sus evidencias.
        jdbcTemplate.update("UPDATE beneficiario_expediente SET estado_asociacion = 'REVOCADO', autorizado = FALSE, fecha_fin = CURRENT_TIMESTAMP WHERE id_beneficiario = ? AND id_expediente = ?",
                b1.getIdBeneficiario(), expCompartido.getIdExpediente());
        assertThat(gatewayGet("/api/v1/mis-expedientes/" + expCompartido.getIdExpediente() + "/reporte-pdf", tokenB1, Map.of())
                .statusCode()).isEqualTo(404);
        String pdfB1PostRevocacion = pdfText(gatewayGetBytes("/api/v1/mis-depositos/reporte-pdf", tokenB1).body());
        assertThat(pdfB1PostRevocacion).doesNotContain("E2E-B1-001").contains("A la fecha de emisi");

        // Beneficiario bloqueado en endpoints internos vía Gateway -> 403
        assertThat(gatewayGet("/api/v1/depositos/" + depB1, tokenB1, Map.of()).statusCode()).isEqualTo(403);
        assertThat(gatewayGet("/api/v1/expedientes/" + expCompartido.getIdExpediente(), tokenB1, Map.of()).statusCode()).isEqualTo(403);
    }

    @Test
    @Order(2)
    @DisplayName("2. E2E Gateway→Judicial→PG16: MODIFICACION_DEPOSITO, exclusión de v3 huérfana y corte inmediato tras desvincular")
    void modificacionVersionada_solicitudOtraVersionYDesvinculacionViaGateway() throws Exception {
        UUID u = UUID.randomUUID();
        String tokenB = issueJwt(u, "ben.mod.e2e", List.of("BENEFICIARIO"),
                List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR", "BENEFICIARIO_DEPOSITO_CONSULTAR"));
        Beneficiario ben = crearBeneficiario(u, "Elena E2E");
        Expediente exp = crearExpediente(2026, "CIVIL");
        asociarActivo(ben, exp);

        long idDeposito = aprobarAltaDepositoViaGateway(
                exp.getIdExpediente(), ben.getIdBeneficiario(),
                "E2E-VER-010", new BigDecimal("3100.00"), "Juzgado Inicial E2E V1", "Motivo V1");

        Long idVersionV1 = jdbcTemplate.queryForObject(
                "SELECT id_version FROM deposito_version WHERE id_deposito = ? AND es_vigente = TRUE",
                Long.class, idDeposito);

        String modJson = """
                {
                  "organoJurisdiccional": "2do Juzgado Modificado E2E V2",
                  "secretario": "Sec. Modificada Segunda",
                  "demandante": "Elena E2E Ayacucho",
                  "demandado": "Demandado Uno",
                  "motivoDeposito": "Motivo Actualizado V2",
                  "motivoCambio": "Actualización administrativa E2E"
                }
                """;
        String datosAnt = "{\"idVersionVigente\":" + idVersionV1 + "}";

        // 1. PENDIENTE -> OBSERVADA -> RECHAZADA mantienen visible V1 sin filtrar borrador
        HttpResponse<String> reg1 = gatewayPost("/api/v1/solicitudes-cambio", tokenRegistrador,
                objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                        idDeposito, null, TipoCambio.MODIFICACION_DEPOSITO, datosAnt, conNumeroVerificado(modJson, idDeposito), null)));
        assertThat(reg1.statusCode()).isEqualTo(201);
        long idSol1 = objectMapper.readTree(reg1.body()).get("idSolicitudCambio").asLong();

        String pdfDurantePendiente = pdfText(gatewayGetBytes("/api/v1/mis-depositos/reporte-pdf", tokenB).body());
        assertThat(pdfDurantePendiente).contains("E2E-VER-010", "Juzgado Inicial E2E V1")
                .doesNotContain("2do Juzgado Modificado E2E V2");

        assertThat(objectMapper.readTree(gatewayGet("/api/v1/mis-depositos/" + idDeposito, tokenB, Map.of()).body())
                .get("idVersionVigente").asLong()).isEqualTo(idVersionV1);

        assertThat(gatewayPost("/api/v1/solicitudes-cambio/" + idSol1 + "/observar", tokenValidador1,
                "{\"motivo\":\"Observación interna confidencial E2E\"}").statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(gatewayGet("/api/v1/mis-depositos/" + idDeposito, tokenB, Map.of()).body())
                .get("organoJurisdiccional").asText()).isEqualTo("Juzgado Inicial E2E V1");

        assertThat(gatewayPost("/api/v1/solicitudes-cambio/" + idSol1 + "/rechazar", tokenValidador2,
                "{\"motivo\":\"Rechazo E2E para nueva ronda\"}").statusCode()).isEqualTo(200);

        // 2. Nueva MODIFICACION_DEPOSITO aprobada vía Gateway publica V2
        HttpResponse<String> reg2 = gatewayPost("/api/v1/solicitudes-cambio", tokenRegistrador,
                objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                        idDeposito, null, TipoCambio.MODIFICACION_DEPOSITO, datosAnt, conNumeroVerificado(modJson, idDeposito), null)));
        assertThat(reg2.statusCode()).isEqualTo(201);
        long idSol2 = objectMapper.readTree(reg2.body()).get("idSolicitudCambio").asLong();

        assertThat(gatewayPost("/api/v1/solicitudes-cambio/" + idSol2 + "/aprobar", tokenValidador2, null)
                .statusCode()).isEqualTo(200);

        Long idVersionV2 = jdbcTemplate.queryForObject(
                "SELECT id_version FROM deposito_version WHERE id_deposito = ? AND es_vigente = TRUE",
                Long.class, idDeposito);
        assertThat(idVersionV2).isNotEqualTo(idVersionV1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria WHERE entidad = 'deposito_judicial' AND id_entidad = ? AND accion = 'DEPOSITO_VERSIONADO'",
                Integer.class, String.valueOf(idDeposito))).isEqualTo(1);

        JsonNode detV2 = objectMapper.readTree(gatewayGet("/api/v1/mis-depositos/" + idDeposito, tokenB, Map.of()).body());
        assertThat(detV2.get("idVersionVigente").asLong()).isEqualTo(idVersionV2);
        assertThat(detV2.get("organoJurisdiccional").asText()).isEqualTo("2do Juzgado Modificado E2E V2");
        assertThat(detV2.get("verificado").asBoolean()).isFalse();
        assertThat(detV2.hasNonNull("fechaUltimaVerificacion")).isFalse();
        String pdfV2 = pdfText(gatewayGetBytes("/api/v1/mis-depositos/reporte-pdf", tokenB).body());
        assertThat(pdfV2).contains("E2E-VER-010", "2do Juzgado Modificado E2E", "V2")
                .doesNotContain("Juzgado Inicial E2E V1");

        // 3. Versión v3 huérfana en PG16 sin solicitud propia: las aprobadas de v1/v2 NO la acreditan
        jdbcTemplate.update("UPDATE deposito_version SET es_vigente = FALSE WHERE id_version = ?", idVersionV2);
        jdbcTemplate.update("""
                INSERT INTO deposito_version (id_deposito, numero_deposito, organo_jurisdiccional, secretario, demandante, demandado, depositante, moneda, monto, motivo_deposito, es_vigente)
                VALUES (?, 'E2E-VER-010', 'Juzgado No Aprobado V3', 'Sec. X', 'Elena E2E Ayacucho', 'Demandado Uno', 'Consignante Real E2E', 'PEN', 3100.00, 'V3 Huérfana E2E', TRUE)
                """, idDeposito);

        assertThat(gatewayGet("/api/v1/mis-depositos/" + idDeposito, tokenB, Map.of()).statusCode()).isEqualTo(404);
        assertThat(gatewayGet("/api/v1/mis-depositos/" + idDeposito + "/historial", tokenB, Map.of()).statusCode()).isEqualTo(404);
        assertThat(objectMapper.readTree(gatewayGet("/api/v1/mis-depositos", tokenB, Map.of()).body())
                .get("totalElements").asLong()).isZero();
        String pdfV3Huerfana = pdfText(gatewayGetBytes("/api/v1/mis-depositos/reporte-pdf", tokenB).body());
        assertThat(pdfV3Huerfana).doesNotContain("E2E-VER-010", "Juzgado No Aprobado V3");

        // 4. Desvinculación real vía API Gateway -> persiste NULL en PostgreSQL 16 y corta de inmediato (403) los 5 endpoints
        HttpResponse<String> desvincularRes = gatewayPost(
                "/api/v1/beneficiarios/" + ben.getIdBeneficiario() + "/vinculacion-usuario/desvincular",
                tokenRegistrador,
                objectMapper.writeValueAsString(new DesvincularUsuarioBeneficiarioRequest(u, "Corte inmediato E2E vía Gateway")));
        assertThat(desvincularRes.statusCode()).isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT id_usuario FROM beneficiario WHERE id_beneficiario = ?", UUID.class, ben.getIdBeneficiario())).isNull();

        for (String uri : List.of(
                "/api/v1/mis-expedientes",
                "/api/v1/mis-expedientes/" + exp.getIdExpediente(),
                "/api/v1/mis-depositos",
                "/api/v1/mis-depositos/" + idDeposito,
                "/api/v1/mis-depositos/" + idDeposito + "/historial")) {
            assertThat(gatewayGet(uri, tokenB, Map.of()).statusCode()).isEqualTo(403);
        }
    }

    @Test
    @Order(3)
    @DisplayName("3. E2E Gateway→Judicial→PG16: paginación, ordenamiento whitelist, errores 400 RFC 7807 y X-Correlation-Id")
    void paginacionOrdenamientoErroresYCorrelacionViaGateway() throws Exception {
        UUID u = UUID.randomUUID();
        String tokenB = issueJwt(u, "ben.pag.e2e", List.of("BENEFICIARIO"),
                List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR", "BENEFICIARIO_DEPOSITO_CONSULTAR"));
        Beneficiario ben = crearBeneficiario(u, "Sofía E2E");
        Expediente expA = crearExpediente(2025, "ALIMENTOS");
        Expediente expB = crearExpediente(2026, "CIVIL");
        asociarActivo(ben, expA);
        asociarActivo(ben, expB);

        long d1 = aprobarAltaDepositoViaGateway(expA.getIdExpediente(), ben.getIdBeneficiario(),
                "E2E-PAG-01", new BigDecimal("300.00"), "Juzgado A", "Motivo A");
        long d2 = aprobarAltaDepositoViaGateway(expA.getIdExpediente(), ben.getIdBeneficiario(),
                "E2E-PAG-02", new BigDecimal("100.00"), "Juzgado B", "Motivo B");
        long d3 = aprobarAltaDepositoViaGateway(expB.getIdExpediente(), ben.getIdBeneficiario(),
                "E2E-PAG-03", new BigDecimal("200.00"), "Juzgado C", "Motivo C");

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_judicial WHERE id_beneficiario = ?", Integer.class, ben.getIdBeneficiario())).isEqualTo(3);

        // Paginación + ordenamiento monto,asc vía Gateway
        JsonNode p0 = objectMapper.readTree(gatewayGet(
                "/api/v1/mis-depositos?page=0&size=2&sort=monto,asc", tokenB,
                Map.of(CORRELATION_HEADER, "e2e-pag-sort-01")).body());
        assertThat(p0.get("totalElements").asLong()).isEqualTo(3L);
        assertThat(p0.get("totalPages").asInt()).isEqualTo(2);
        assertThat(p0.get("content").get(0).get("idDeposito").asLong()).isEqualTo(d2);
        assertThat(p0.get("content").get(1).get("idDeposito").asLong()).isEqualTo(d3);

        JsonNode p1 = objectMapper.readTree(gatewayGet(
                "/api/v1/mis-depositos?page=1&size=2&sort=monto,asc", tokenB, Map.of()).body());
        assertThat(p1.get("content").get(0).get("idDeposito").asLong()).isEqualTo(d1);
        assertThat(p1.get("last").asBoolean()).isTrue();

        // Paginación en /mis-expedientes
        JsonNode expPage0 = objectMapper.readTree(gatewayGet(
                "/api/v1/mis-expedientes?page=0&size=1&sort=anio,asc", tokenB, Map.of()).body());
        assertThat(expPage0.get("totalElements").asLong()).isEqualTo(2L);
        assertThat(expPage0.get("content").get(0).get("idExpediente").asLong()).isEqualTo(expA.getIdExpediente());

        // Errores 400 RFC 7807 + propagación / saneamiento de X-Correlation-Id
        for (String badUri : List.of(
                "/api/v1/mis-depositos?sort=beneficiario.dni,asc",
                "/api/v1/mis-expedientes?size=51",
                "/api/v1/mis-depositos?page=-1",
                "/api/v1/mis-depositos?estado=ESTADO_INVALIDO")) {
            HttpResponse<String> badRes = gatewayGet(badUri, tokenB, Map.of(CORRELATION_HEADER, "e2e-bad-param-400"));
            assertThat(badRes.statusCode()).isEqualTo(400);
            assertThat(badRes.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
            assertThat(badRes.headers().firstValue(CORRELATION_HEADER).orElse("")).isEqualTo("e2e-bad-param-400");
        }

        HttpResponse<String> badCidRes = gatewayGet("/api/v1/mis-expedientes", tokenB, Map.of(CORRELATION_HEADER, "x!"));
        assertThat(badCidRes.statusCode()).isEqualTo(200);
        assertThat(badCidRes.headers().firstValue(CORRELATION_HEADER).orElse(""))
                .matches(UUID_PATTERN)
                .doesNotContain("x!");
    }

    /**
     * TASK-UX-03C (D5): el número oficial verificado es obligatorio al registrar MODIFICACION_DEPOSITO. Se añade el
     * número real del depósito al inicio del payload sin alterar el resto del JSON.
     */
    private String conNumeroVerificado(String payload, Number idDeposito) {
        String numero = jdbcTemplate.queryForObject(
                "SELECT numero_deposito FROM deposito_judicial WHERE id_deposito = ?", String.class, idDeposito);
        int llave = payload.indexOf('{');
        return payload.substring(0, llave + 1) + "\"numeroDepositoVerificado\":\"" + numero + "\","
                + payload.substring(llave + 1);
    }
}
