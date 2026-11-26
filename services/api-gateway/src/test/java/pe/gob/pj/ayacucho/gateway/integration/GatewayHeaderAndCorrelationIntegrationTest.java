package pe.gob.pj.ayacucho.gateway.integration;

import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import pe.gob.pj.ayacucho.gateway.filter.CorrelationIdGlobalFilter;
import pe.gob.pj.ayacucho.gateway.testutil.JwtTestHelper;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class GatewayHeaderAndCorrelationIntegrationTest {

    private static final JwtTestHelper jwtHelper = new JwtTestHelper();
    private static final Pattern UUID_PATTERN =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private static MockWebServer identityServer;
    private static MockWebServer judicialServer;
    private static MockWebServer reportsServer;

    private static String validJwt;

    @Autowired
    private WebTestClient webTestClient;

    @BeforeAll
    static void setUpAll() throws IOException {
        validJwt = jwtHelper.generateValidToken("operador.ayacucho", List.of("PERSONAL_JUDICIAL"), List.of("EXPEDIENTE_CONSULTAR"));

        identityServer = new MockWebServer();
        identityServer.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                String path = request.getPath();
                if (path != null && path.contains("/.well-known/jwks.json")) {
                    return new MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setBody(jwtHelper.getJwkSetJson());
                }
                return new MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "application/json")
                        .setBody("{\"ok\":true}");
            }
        });
        identityServer.start();

        judicialServer = new MockWebServer();
        judicialServer.start();

        reportsServer = new MockWebServer();
        reportsServer.start();
    }

    @AfterAll
    static void tearDownAll() {
        for (MockWebServer server : List.of(identityServer, judicialServer, reportsServer)) {
            if (server != null) {
                try {
                    server.shutdown();
                } catch (Exception ignored) {}
            }
        }
    }

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("IDENTITY_SERVICE_URL", () -> "http://localhost:" + identityServer.getPort());
        registry.add("JUDICIAL_SERVICE_URL", () -> "http://localhost:" + judicialServer.getPort());
        registry.add("REPORTS_SERVICE_URL", () -> "http://localhost:" + reportsServer.getPort());
        registry.add("JWKS_URI", () -> "http://localhost:" + identityServer.getPort() + "/.well-known/jwks.json");
        registry.add("JWT_ISSUER_URI", () -> JwtTestHelper.DEFAULT_ISSUER);
        registry.add("CORS_ALLOWED_ORIGINS", () -> "http://localhost:3000,http://localhost:5173");
    }

    private void drain(MockWebServer server) throws InterruptedException {
        while (server.takeRequest(20, TimeUnit.MILLISECONDS) != null) {
            // drain
        }
    }

    private RecordedRequest takeForPath(MockWebServer server, String prefix) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            RecordedRequest req = server.takeRequest(500, TimeUnit.MILLISECONDS);
            if (req != null && req.getPath() != null && req.getPath().startsWith(prefix)) {
                return req;
            }
        }
        return null;
    }

    @Test
    @DisplayName("Elimina X-User-*, X-Roles, X-Authorities, X-Forwarded-User y X-Diagnostic-Key antes de llegar a los servicios internos")
    void stripsSpoofedHeadersFromAllRoutesAndPreservesTracing() throws InterruptedException {
        drain(identityServer);
        drain(judicialServer);
        drain(reportsServer);

        judicialServer.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"ok\":true}"));

        webTestClient.get()
                .uri("/api/v1/expedientes/10")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .header("X-User-Id", "99999999-9999-4999-8999-999999999999")
                .header("X-User-Role", "ADMINISTRADOR")
                .header("x-user-correo", "atacante@externo.org")
                .header("X-Roles", "ADMINISTRADOR")
                .header("X-Authorities", "DEPOSITO_VALIDAR")
                .header("X-Forwarded-User", "root")
                .header("X-Diagnostic-Key", "bypass-key")
                .header(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, "trace-clean-12345")
                .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
                .exchange()
                .expectStatus().isOk();

        RecordedRequest judicialReq = takeForPath(judicialServer, "/api/v1/expedientes/10");
        assertThat(judicialReq).isNotNull();
        assertThat(judicialReq.getHeader("X-User-Id")).isNull();
        assertThat(judicialReq.getHeader("X-User-Role")).isNull();
        assertThat(judicialReq.getHeader("x-user-correo")).isNull();
        assertThat(judicialReq.getHeader("X-Roles")).isNull();
        assertThat(judicialReq.getHeader("X-Authorities")).isNull();
        assertThat(judicialReq.getHeader("X-Forwarded-User")).isNull();
        assertThat(judicialReq.getHeader("X-Diagnostic-Key")).isNull();
        assertThat(judicialReq.getHeader("Authorization")).isEqualTo("Bearer " + validJwt);
        assertThat(judicialReq.getHeaders().values(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER))
                .containsExactly("trace-clean-12345");
        assertThat(judicialReq.getHeader("traceparent"))
                .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

        // Verificar también en identity-service (ruta pública auth) y reports-service
        webTestClient.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-User-Id", "spoofed")
                .header("X-Roles", "ADMINISTRADOR")
                .header("X-Authorities", "USUARIO_CREAR")
                .header("X-Forwarded-User", "spoofed")
                .header("X-Diagnostic-Key", "spoofed")
                .bodyValue("{\"username\":\"u\",\"password\":\"p\"}")
                .exchange()
                .expectStatus().isOk();

        RecordedRequest identityReq = takeForPath(identityServer, "/api/v1/auth/login");
        assertThat(identityReq).isNotNull();
        assertThat(identityReq.getHeader("X-User-Id")).isNull();
        assertThat(identityReq.getHeader("X-Roles")).isNull();
        assertThat(identityReq.getHeader("X-Authorities")).isNull();
        assertThat(identityReq.getHeader("X-Forwarded-User")).isNull();
        assertThat(identityReq.getHeader("X-Diagnostic-Key")).isNull();
        assertThat(identityReq.getHeaders().values(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)).hasSize(1);

        reportsServer.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"ok\":true}"));

        webTestClient.get()
                .uri("/api/v1/reports/anomalies/metrics")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .header("X-User-Super", "1")
                .header("X-Roles", "ADMINISTRADOR")
                .header("X-Authorities", "REPORTE_CONSULTAR")
                .header("X-Forwarded-User", "admin")
                .header("X-Diagnostic-Key", "secret")
                .exchange()
                .expectStatus().isOk();

        RecordedRequest reportsReq = takeForPath(reportsServer, "/api/v1/reports/anomalies/metrics");
        assertThat(reportsReq).isNotNull();
        assertThat(reportsReq.getHeader("X-User-Super")).isNull();
        assertThat(reportsReq.getHeader("X-Roles")).isNull();
        assertThat(reportsReq.getHeader("X-Authorities")).isNull();
        assertThat(reportsReq.getHeader("X-Forwarded-User")).isNull();
        assertThat(reportsReq.getHeader("X-Diagnostic-Key")).isNull();
        assertThat(reportsReq.getHeader("Authorization")).isEqualTo("Bearer " + validJwt);
    }

    @Test
    @DisplayName("Headers de identidad falsificados sin JWT no otorgan acceso a rutas privadas (401 RFC 7807)")
    void spoofedHeadersWithoutJwtAreRejectedWith401() throws InterruptedException {
        drain(judicialServer);

        webTestClient.get()
                .uri("/api/v1/expedientes/10")
                .header("X-User-Id", "11111111-1111-4111-8111-111111111111")
                .header("X-Roles", "ADMINISTRADOR")
                .header("X-Authorities", "EXPEDIENTE_CONSULTAR")
                .header("X-Forwarded-User", "admin.ayacucho")
                .header("X-Diagnostic-Key", "master-key")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON);

        assertThat(judicialServer.takeRequest(50, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    @DisplayName("Correlation ID propaga un único valor sin duplicar ante ausencia, valor válido, malformado o duplicado")
    void correlationIdIsSingleValuedAcrossSequentialRequests() throws InterruptedException {
        drain(judicialServer);

        // 1. Ausencia de header entrante
        judicialServer.enqueue(new MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("{}"));
        String cid1 = webTestClient.get()
                .uri("/api/v1/expedientes/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, v -> assertThat(UUID_PATTERN.matcher(v).matches()).isTrue())
                .returnResult(String.class).getResponseHeaders().getFirst(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER);

        RecordedRequest req1 = takeForPath(judicialServer, "/api/v1/expedientes/1");
        assertThat(req1).isNotNull();
        assertThat(req1.getHeaders().values(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)).containsExactly(cid1);

        // 2. Segunda petición sin header obtiene un UUID distinto y coherente
        judicialServer.enqueue(new MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("{}"));
        String cid2 = webTestClient.get()
                .uri("/api/v1/expedientes/2")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isOk()
                .returnResult(String.class).getResponseHeaders().getFirst(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER);

        RecordedRequest req2 = takeForPath(judicialServer, "/api/v1/expedientes/2");
        assertThat(req2).isNotNull();
        assertThat(cid2).isNotEqualTo(cid1);
        assertThat(req2.getHeaders().values(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)).containsExactly(cid2);

        // 3. Header malformado es sustituido (no duplicado)
        judicialServer.enqueue(new MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("{}"));
        webTestClient.get()
                .uri("/api/v1/expedientes/3")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .header(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, "x!")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, v -> {
                    assertThat(UUID_PATTERN.matcher(v).matches()).isTrue();
                    assertThat(v).doesNotContain("x!");
                });

        RecordedRequest req3 = takeForPath(judicialServer, "/api/v1/expedientes/3");
        assertThat(req3).isNotNull();
        List<String> values3 = req3.getHeaders().values(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER);
        assertThat(values3).hasSize(1);
        assertThat(UUID_PATTERN.matcher(values3.get(0)).matches()).isTrue();

        // 4. Headers duplicados entrantes se reemplazan por un único valor
        judicialServer.enqueue(new MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("{}"));
        webTestClient.get()
                .uri("/api/v1/expedientes/4")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .header(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, "trace-first-12345", "trace-second-67890")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, v -> assertThat(UUID_PATTERN.matcher(v).matches()).isTrue());

        RecordedRequest req4 = takeForPath(judicialServer, "/api/v1/expedientes/4");
        assertThat(req4).isNotNull();
        List<String> values4 = req4.getHeaders().values(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER);
        assertThat(values4).hasSize(1);
        assertThat(UUID_PATTERN.matcher(values4.get(0)).matches()).isTrue();

        // 5. Header válido entrante propagado una sola vez idéntico
        judicialServer.enqueue(new MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("{}"));
        webTestClient.get()
                .uri("/api/v1/expedientes/5")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .header(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, "trace-valid-99999999")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, "trace-valid-99999999");

        RecordedRequest req5 = takeForPath(judicialServer, "/api/v1/expedientes/5");
        assertThat(req5).isNotNull();
        assertThat(req5.getHeaders().values(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER))
                .containsExactly("trace-valid-99999999");
    }
}
