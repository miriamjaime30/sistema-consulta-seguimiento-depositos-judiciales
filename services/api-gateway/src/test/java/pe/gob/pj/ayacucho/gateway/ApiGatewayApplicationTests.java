package pe.gob.pj.ayacucho.gateway;

import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import pe.gob.pj.ayacucho.gateway.filter.CorrelationIdGlobalFilter;
import pe.gob.pj.ayacucho.gateway.testutil.JwtTestHelper;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ApiGatewayApplicationTests {

    private static final JwtTestHelper jwtHelper = new JwtTestHelper();
    private static MockWebServer identityMockServer;
    private static MockWebServer judicialMockServer;
    private static MockWebServer reportsMockServer;

    private static final Pattern UUID_PATTERN =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    @Autowired
    private WebTestClient webTestClient;

    @org.springframework.boot.test.web.server.LocalServerPort
    private int localPort;

    private static String validJwt;
    private static String expiredJwt;
    private static String wrongIssuerJwt;
    private static String invalidSignatureJwt;

    @BeforeAll
    static void setUpAll() throws IOException {
        validJwt = jwtHelper.generateValidToken("admin.ayacucho", "ROLE_ADMIN");
        expiredJwt = jwtHelper.generateExpiredToken("admin.ayacucho");
        wrongIssuerJwt = jwtHelper.generateWrongIssuerToken("admin.ayacucho");
        invalidSignatureJwt = jwtHelper.generateInvalidSignatureToken("admin.ayacucho");

        // Servidor mock para identity-service y endpoint JWKS
        identityMockServer = new MockWebServer();
        identityMockServer.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                String path = request.getPath();
                if (path != null && path.contains("/.well-known/jwks.json")) {
                    return new MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setBody(jwtHelper.getJwkSetJson());
                }
                if (path != null && path.contains("/api/v1/auth/login")) {
                    return new MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setBody("{\"accessToken\":\"mocked-token-xyz\",\"tokenType\":\"Bearer\"}");
                }
                return new MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "application/json")
                        .setBody("{\"service\":\"identity\",\"status\":\"ok\"}");
            }
        });
        identityMockServer.start();

        // Servidor mock para judicial-service
        judicialMockServer = new MockWebServer();
        judicialMockServer.start();

        // Servidor mock para reports-service
        reportsMockServer = new MockWebServer();
        reportsMockServer.start();
    }

    @AfterAll
    static void tearDownAll() {
        if (identityMockServer != null) {
            try {
                identityMockServer.shutdown();
            } catch (Exception ignored) {}
        }
        if (judicialMockServer != null) {
            try {
                judicialMockServer.shutdown();
            } catch (Exception ignored) {}
        }
        if (reportsMockServer != null) {
            try {
                reportsMockServer.shutdown();
            } catch (Exception ignored) {}
        }
    }

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("IDENTITY_SERVICE_URL", () -> "http://localhost:" + identityMockServer.getPort());
        registry.add("JUDICIAL_SERVICE_URL", () -> "http://localhost:" + judicialMockServer.getPort());
        registry.add("REPORTS_SERVICE_URL", () -> "http://localhost:" + reportsMockServer.getPort());
        registry.add("JWKS_URI", () -> "http://localhost:" + identityMockServer.getPort() + "/.well-known/jwks.json");
        registry.add("JWT_ISSUER_URI", () -> JwtTestHelper.DEFAULT_ISSUER);
        registry.add("CORS_ALLOWED_ORIGINS", () -> "http://localhost:3000,http://localhost:5173");
        registry.add("GATEWAY_CONNECT_TIMEOUT_MS", () -> "1000");
        registry.add("GATEWAY_RESPONSE_TIMEOUT", () -> "1s");
    }

    private void drainMockServer(MockWebServer server) {
        try {
            while (server.takeRequest(20, TimeUnit.MILLISECONDS) != null) {
                // vaciar peticiones previas
            }
        } catch (InterruptedException ignored) {}
    }

    private RecordedRequest takeRequestForPath(MockWebServer server, String expectedPath) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            RecordedRequest req = server.takeRequest(500, TimeUnit.MILLISECONDS);
            if (req != null && req.getPath() != null && req.getPath().startsWith(expectedPath)) {
                return req;
            }
        }
        return null;
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 01: Inicio de contexto del Gateway
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(1)
    @DisplayName("01. Contexto Spring Boot y WebFlux se inicializa exitosamente")
    void test01_contextLoads() {
        assertThat(webTestClient).isNotNull();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 02: Enrutamiento a identity-service (/api/v1/auth/login)
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(2)
    @DisplayName("02. Enrutamiento público a identity-service (/api/v1/auth/login)")
    void test02_routingToIdentityLogin() throws InterruptedException {
        webTestClient.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"username\":\"admin\",\"password\":\"clave123\"}")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.accessToken").isEqualTo("mocked-token-xyz");

        RecordedRequest req = takeRequestForPath(identityMockServer, "/api/v1/auth/login");
        assertThat(req).isNotNull();
        assertThat(req.getPath()).isEqualTo("/api/v1/auth/login");
        assertThat(req.getMethod()).isEqualTo("POST");
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 03: Enrutamiento a judicial-service con JWT válido
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(3)
    @DisplayName("03. Enrutamiento a judicial-service (/api/v1/expedientes) con JWT válido")
    void test03_routingToJudicialWithValidJwt() throws InterruptedException {
        judicialMockServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("[{\"id\":101,\"numero\":\"00045-2026-0-0501-JR-PE-01\"}]"));

        webTestClient.get()
                .uri("/api/v1/expedientes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$[0].numero").isEqualTo("00045-2026-0-0501-JR-PE-01");

        RecordedRequest req = takeRequestForPath(judicialMockServer, "/api/v1/expedientes");
        assertThat(req).isNotNull();
        assertThat(req.getPath()).isEqualTo("/api/v1/expedientes");
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 04: Propagación verbatim de Authorization: Bearer <JWT>
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(4)
    @DisplayName("04. Propagación íntegra y textual de cabecera Authorization: Bearer <JWT>")
    void test04_authorizationBearerVerbatimPropagation() throws InterruptedException {
        judicialMockServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"result\":\"authorized\"}"));

        webTestClient.get()
                .uri("/api/v1/expedientes/101")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isOk();

        RecordedRequest req = takeRequestForPath(judicialMockServer, "/api/v1/expedientes/101");
        assertThat(req).isNotNull();
        assertThat(req.getHeader("Authorization")).isEqualTo("Bearer " + validJwt);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 05: Rechazo de token con firma RS256 inválida (401 RFC 7807)
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(5)
    @DisplayName("05. Rechazo con 401 RFC 7807 ante firma RS256 inválida o no confiable")
    void test05_rejectInvalidJwtSignature() {
        webTestClient.get()
                .uri("/api/v1/expedientes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + invalidSignatureJwt)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401)
                .jsonPath("$.title").isEqualTo("No autorizado")
                .jsonPath("$.detail").isNotEmpty()
                .jsonPath("$.correlationId").isNotEmpty();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 06: Rechazo de token JWT expirado (401 RFC 7807)
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(6)
    @DisplayName("06. Rechazo con 401 RFC 7807 ante token JWT expirado")
    void test06_rejectExpiredJwt() {
        webTestClient.get()
                .uri("/api/v1/expedientes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredJwt)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401)
                .jsonPath("$.title").isEqualTo("No autorizado")
                .jsonPath("$.correlationId").isNotEmpty();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 07: Validación estricta del emisor (issuer) esperado (401 RFC 7807)
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(7)
    @DisplayName("07. Validación de issuer esperado (https://pj.ayacucho.gob.pe/identity)")
    void test07_validateIssuer() {
        webTestClient.get()
                .uri("/api/v1/expedientes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongIssuerJwt)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401)
                .jsonPath("$.title").isEqualTo("No autorizado");
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 08: Acceso público a /login y JWKS sin token
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(8)
    @DisplayName("08. Acceso público sin cabecera Authorization a /.well-known/jwks.json y /login")
    void test08_publicAccessToLoginAndJwksWithoutToken() {
        // Acceso público a JWKS
        webTestClient.get()
                .uri("/.well-known/jwks.json")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.keys").isArray();

        // Acceso público a login
        webTestClient.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"username\":\"operador\",\"password\":\"clave\"}")
                .exchange()
                .expectStatus().isOk();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 09: Generación y propagación de Correlation ID
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(9)
    @DisplayName("09. Generación automática y propagación de Correlation ID (X-Correlation-Id)")
    void test09_correlationIdGenerationAndPropagation() throws InterruptedException {
        drainMockServer(identityMockServer);

        // Caso A: Sin cabecera entrante -> Gateway genera UUID v4 y lo propaga
        webTestClient.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"username\":\"user1\",\"password\":\"pwd\"}")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, val -> {
                    assertThat(val).isNotNull();
                    assertThat(UUID_PATTERN.matcher(val).matches()).isTrue();
                });

        RecordedRequest reqA = takeRequestForPath(identityMockServer, "/api/v1/auth/login");
        assertThat(reqA).isNotNull();
        String propagatedIdA = reqA.getHeader(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER);
        assertThat(propagatedIdA).isNotNull();
        assertThat(UUID_PATTERN.matcher(propagatedIdA).matches()).isTrue();

        drainMockServer(identityMockServer);

        // Caso B: Con cabecera válida -> Gateway la acepta, propaga y retorna idéntica
        String customId = "trace-ayacucho-987654321";
        webTestClient.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .header(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, customId)
                .bodyValue("{\"username\":\"user2\",\"password\":\"pwd\"}")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, customId);

        RecordedRequest reqB = takeRequestForPath(identityMockServer, "/api/v1/auth/login");
        assertThat(reqB).isNotNull();
        assertThat(reqB.getHeader(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)).isEqualTo(customId);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 10: Preflight CORS y cabeceras de seguridad
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(10)
    @DisplayName("10. Respuesta a preflight CORS OPTIONS con orígenes permitidos")
    void test10_corsPreflightAndHeaders() {
        webTestClient.options()
                .uri("http://localhost:" + localPort + "/api/v1/auth/login")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization,Content-Type,X-Correlation-Id")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000")
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 11: Timeout hacia servicio downstream (504 Gateway Timeout RFC 7807)
    // Se ejecuta con judicialMockServer aún activo antes de cerrarlo en el test 12
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(11)
    @DisplayName("11. Retorno 504 Gateway Timeout en formato RFC 7807 ante retardo downstream")
    void test11_gatewayTimeout504() {
        // Encolar respuesta con retardo mayor al timeout configurado (1s)
        judicialMockServer.enqueue(new MockResponse()
                .setHeadersDelay(2500, TimeUnit.MILLISECONDS)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"delayed\":true}"));

        webTestClient.get()
                .uri("/api/v1/expedientes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.GATEWAY_TIMEOUT)
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo(504)
                .jsonPath("$.title").isEqualTo("Tiempo de espera agotado")
                .jsonPath("$.detail").isNotEmpty()
                .jsonPath("$.correlationId").isNotEmpty();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 12: Caída de conectividad con microservicio downstream (503 Service Unavailable)
    // Se ejecuta al final cerrando judicialMockServer para generar ConnectException real
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(12)
    @DisplayName("12. Retorno 503 Service Unavailable en formato RFC 7807 ante caída downstream")
    void test12_serviceUnavailable503() throws IOException {
        // Forzar cierre de judicialMockServer para simular fallo de conexión
        judicialMockServer.shutdown();

        webTestClient.get()
                .uri("/api/v1/expedientes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo(503)
                .jsonPath("$.title").isEqualTo("Servicio no disponible")
                .jsonPath("$.detail").isNotEmpty()
                .jsonPath("$.correlationId").isNotEmpty();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 13: Enrutamiento a reports-service (/api/v1/reports/expedientes/{id}/timeline)
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(13)
    @DisplayName("13. Enrutamiento a reports-service (/timeline) con JWT válido y propagación de cabecera")
    void test13_routingToReportsTimeline() throws InterruptedException {
        reportsMockServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"expedienteId\":101,\"numeroExpediente\":\"00045-2026-0-0501-JR-PE-01\",\"totalEventos\":2}"));

        webTestClient.get()
                .uri("/api/v1/reports/expedientes/101/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.expedienteId").isEqualTo(101)
                .jsonPath("$.numeroExpediente").isEqualTo("00045-2026-0-0501-JR-PE-01");

        RecordedRequest req = takeRequestForPath(reportsMockServer, "/api/v1/reports/expedientes/101/timeline");
        assertThat(req).isNotNull();
        assertThat(req.getPath()).isEqualTo("/api/v1/reports/expedientes/101/timeline");
        assertThat(req.getMethod()).isEqualTo("GET");
        assertThat(req.getHeader("Authorization")).isEqualTo("Bearer " + validJwt);
        assertThat(req.getHeader(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)).isNotEmpty();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 14: Enrutamiento a reports-service (/api/v1/reports/expedientes/{id}/resumen)
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(14)
    @DisplayName("14. Enrutamiento a reports-service (/resumen) con JWT válido")
    void test14_routingToReportsResumen() throws InterruptedException {
        reportsMockServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"expedienteId\":101,\"numeroExpediente\":\"00045-2026-0-0501-JR-PE-01\",\"estadoActual\":\"EN_TRAMITE\"}"));

        webTestClient.get()
                .uri("/api/v1/reports/expedientes/101/resumen")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.expedienteId").isEqualTo(101)
                .jsonPath("$.estadoActual").isEqualTo("EN_TRAMITE");

        RecordedRequest req = takeRequestForPath(reportsMockServer, "/api/v1/reports/expedientes/101/resumen");
        assertThat(req).isNotNull();
        assertThat(req.getPath()).isEqualTo("/api/v1/reports/expedientes/101/resumen");
        assertThat(req.getHeader("Authorization")).isEqualTo("Bearer " + validJwt);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 15: Enrutamiento a reports-service (/api/v1/reports/events/{id}/status)
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(15)
    @DisplayName("15. Enrutamiento a reports-service (/events/{id}/status) con JWT válido")
    void test15_routingToReportsEventStatus() throws InterruptedException {
        String eventId = "d9b4c0de-0000-4000-8000-000000000001";
        reportsMockServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"eventId\":\"" + eventId + "\",\"estadoProcesamiento\":\"PROCESADO\",\"tipoEvento\":\"EXPEDIENTE_REGISTRADO\"}"));

        webTestClient.get()
                .uri("/api/v1/reports/events/" + eventId + "/status")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.eventId").isEqualTo(eventId)
                .jsonPath("$.estadoProcesamiento").isEqualTo("PROCESADO");

        RecordedRequest req = takeRequestForPath(reportsMockServer, "/api/v1/reports/events/" + eventId + "/status");
        assertThat(req).isNotNull();
        assertThat(req.getPath()).isEqualTo("/api/v1/reports/events/" + eventId + "/status");
        assertThat(req.getHeader("Authorization")).isEqualTo("Bearer " + validJwt);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 16: Enrutamiento a reports-service (/api/v1/reports/anomalies/metrics)
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(16)
    @DisplayName("16. Enrutamiento a reports-service (/anomalies/metrics) con JWT válido")
    void test16_routingToReportsAnomalyMetrics() throws InterruptedException {
        reportsMockServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"totalAnomalias\":0,\"totalDuplicados\":0,\"totalInconsistencias\":0}"));

        webTestClient.get()
                .uri("/api/v1/reports/anomalies/metrics")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.totalAnomalias").isEqualTo(0);

        RecordedRequest req = takeRequestForPath(reportsMockServer, "/api/v1/reports/anomalies/metrics");
        assertThat(req).isNotNull();
        assertThat(req.getPath()).isEqualTo("/api/v1/reports/anomalies/metrics");
        assertThat(req.getHeader("Authorization")).isEqualTo("Bearer " + validJwt);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 17: Rechazo de solicitudes a reports-service sin JWT (401 RFC 7807)
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(17)
    @DisplayName("17. Rechazo con 401 RFC 7807 ante solicitudes a reports-service sin cabecera Authorization")
    void test17_reportsRequiresAuthentication401() {
        webTestClient.get()
                .uri("/api/v1/reports/expedientes/101/timeline")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401)
                .jsonPath("$.title").isEqualTo("No autorizado")
                .jsonPath("$.detail").isNotEmpty()
                .jsonPath("$.correlationId").isNotEmpty();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 18: Rechazo de solicitudes a reports-service con JWT expirado o inválido
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(18)
    @DisplayName("18. Rechazo con 401 RFC 7807 ante tokens expirados, firmas inválidas o emisor incorrecto")
    void test18_reportsRejectsInvalidOrExpiredJwt401() {
        // Token expirado
        webTestClient.get()
                .uri("/api/v1/reports/expedientes/101/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredJwt)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401);

        // Firma inválida
        webTestClient.get()
                .uri("/api/v1/reports/expedientes/101/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + invalidSignatureJwt)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401);

        // Emisor incorrecto
        webTestClient.get()
                .uri("/api/v1/reports/expedientes/101/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongIssuerJwt)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 19: Propagación y conservación de X-Correlation-Id en reports-service
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(19)
    @DisplayName("19. Generación, preservación y propagación de Correlation ID hacia reports-service")
    void test19_reportsCorrelationIdPropagation() throws InterruptedException {
        drainMockServer(reportsMockServer);

        // Caso A: Sin cabecera entrante -> Generación automática
        reportsMockServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"status\":\"ok\"}"));

        webTestClient.get()
                .uri("/api/v1/reports/expedientes/101/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, val -> {
                    assertThat(val).isNotNull();
                    assertThat(UUID_PATTERN.matcher(val).matches()).isTrue();
                });

        RecordedRequest reqA = takeRequestForPath(reportsMockServer, "/api/v1/reports/expedientes/101/timeline");
        assertThat(reqA).isNotNull();
        String propagatedIdA = reqA.getHeader(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER);
        assertThat(propagatedIdA).isNotNull();
        assertThat(UUID_PATTERN.matcher(propagatedIdA).matches()).isTrue();

        drainMockServer(reportsMockServer);

        // Caso B: Con cabecera válida provista por el cliente
        String customId = "trace-reports-custom-55555";
        reportsMockServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"status\":\"ok\"}"));

        webTestClient.get()
                .uri("/api/v1/reports/expedientes/101/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .header(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, customId)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, customId);

        RecordedRequest reqB = takeRequestForPath(reportsMockServer, "/api/v1/reports/expedientes/101/timeline");
        assertThat(reqB).isNotNull();
        assertThat(reqB.getHeader(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)).isEqualTo(customId);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 20: Retorno controlado de HTTP 403 Forbidden desde reports-service
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(20)
    @DisplayName("20. Transmisión íntegra de HTTP 403 Forbidden cuando reports-service rechaza por falta de permisos")
    void test20_reportsForbidden403Propagation() throws InterruptedException {
        reportsMockServer.enqueue(new MockResponse()
                .setResponseCode(403)
                .setHeader("Content-Type", MediaType.APPLICATION_PROBLEM_JSON_VALUE)
                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/forbidden\",\"title\":\"Acceso denegado\",\"status\":403,\"detail\":\"Permiso REPORTE_CONSULTAR requerido\"}"));

        webTestClient.get()
                .uri("/api/v1/reports/expedientes/101/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo(403)
                .jsonPath("$.title").isEqualTo("Acceso denegado")
                .jsonPath("$.detail").isEqualTo("Permiso REPORTE_CONSULTAR requerido");

        RecordedRequest req = takeRequestForPath(reportsMockServer, "/api/v1/reports/expedientes/101/timeline");
        assertThat(req).isNotNull();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 21: Timeout hacia reports-service (504 Gateway Timeout RFC 7807)
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(21)
    @DisplayName("21. Retorno 504 Gateway Timeout en formato RFC 7807 ante retardo en reports-service")
    void test21_reportsTimeout504() {
        reportsMockServer.enqueue(new MockResponse()
                .setHeadersDelay(2500, TimeUnit.MILLISECONDS)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"delayed\":true}"));

        webTestClient.get()
                .uri("/api/v1/reports/expedientes/101/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.GATEWAY_TIMEOUT)
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo(504)
                .jsonPath("$.title").isEqualTo("Tiempo de espera agotado")
                .jsonPath("$.detail").isNotEmpty()
                .jsonPath("$.correlationId").isNotEmpty();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TEST 22: Caída de conectividad con reports-service (503 Service Unavailable)
    // Se ejecuta al final cerrando reportsMockServer
    // ─────────────────────────────────────────────────────────────────────────────
    @Test
    @Order(22)
    @DisplayName("22. Retorno 503 Service Unavailable en formato RFC 7807 ante caída de reports-service")
    void test22_reportsServiceUnavailable503() throws IOException, InterruptedException {
        // Esperar a que concluya el retardo remanente del test 21 (2.5s) para liberar el socket antes de apagar
        Thread.sleep(1600);
        reportsMockServer.shutdown();

        webTestClient.get()
                .uri("/api/v1/reports/expedientes/101/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo(503)
                .jsonPath("$.title").isEqualTo("Servicio no disponible")
                .jsonPath("$.detail").isNotEmpty()
                .jsonPath("$.correlationId").isNotEmpty();
    }
}
