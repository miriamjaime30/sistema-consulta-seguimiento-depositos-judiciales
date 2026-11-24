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
    }

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("IDENTITY_SERVICE_URL", () -> "http://localhost:" + identityMockServer.getPort());
        registry.add("JUDICIAL_SERVICE_URL", () -> "http://localhost:" + judicialMockServer.getPort());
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
}
