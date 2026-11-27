package pe.gob.pj.ayacucho.gateway.integration;

import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import pe.gob.pj.ayacucho.gateway.testutil.JwtTestHelper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class GatewayCorsAndActuatorIntegrationTest {

    private static final JwtTestHelper jwtHelper = new JwtTestHelper();

    private static MockWebServer identityServer;
    private static MockWebServer judicialServer;
    private static MockWebServer reportsServer;

    private static String validJwt;

    @Autowired
    private WebTestClient webTestClient;

    @LocalServerPort
    private int localPort;

    @BeforeAll
    static void setUpAll() throws IOException {
        validJwt = jwtHelper.generateValidToken(
                "55555555-5555-4555-8555-555555555555",
                List.of("BENEFICIARIO"),
                List.of("REPORTE_PROPIO_CONSULTAR"));

        identityServer = new MockWebServer();
        identityServer.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                if (request.getPath() != null && request.getPath().contains("/.well-known/jwks.json")) {
                    return new MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setBody(jwtHelper.getJwkSetJson());
                }
                return new MockResponse().setResponseCode(200).setBody("{\"ok\":true}");
            }
        });
        identityServer.start();

        judicialServer = new MockWebServer();
        judicialServer.start();

        reportsServer = new MockWebServer();
        reportsServer.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                if (request.getPath() != null && request.getPath().equals("/api/v1/reports/mis-expedientes/consolidado/pdf")) {
                    Buffer pdfBytes = new Buffer().write("%PDF-1.4\n%Mock".getBytes(StandardCharsets.US_ASCII));
                    return new MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", MediaType.APPLICATION_PDF_VALUE)
                            .setHeader("Content-Disposition", "attachment; filename=\"consolidado-beneficiario.pdf\"")
                            .setHeader("Cache-Control", "no-store")
                            .setBody(pdfBytes);
                }
                return new MockResponse().setResponseCode(404);
            }
        });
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

    @Test
    @DisplayName("CORS permite orígenes configurados, rechaza no autorizados y rechaza headers no confiables como X-Diagnostic-Key")
    void corsStrictOriginsAndHeadersEnforcement() {
        String baseUrl = "http://localhost:" + localPort;

        // Preflight válido
        webTestClient.options()
                .uri(baseUrl + "/api/v1/reports/mis-expedientes/consolidado/pdf")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization,X-Correlation-Id")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000")
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true")
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, val -> {
                    assertThat(val).doesNotContain("*");
                    assertThat(val).doesNotContain("X-Diagnostic-Key");
                });

        // Preflight con origen externo no permitido
        webTestClient.options()
                .uri(baseUrl + "/api/v1/reports/mis-expedientes/consolidado/pdf")
                .header(HttpHeaders.ORIGIN, "https://atacante.example.com")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);

        // Preflight solicitando header eliminado X-Diagnostic-Key es rechazado
        webTestClient.options()
                .uri(baseUrl + "/api/v1/reports/mis-expedientes/consolidado/pdf")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "X-Diagnostic-Key")
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
    }

    @Test
    @DisplayName("Descarga PDF cross-origin expone Content-Disposition y X-Correlation-Id")
    void corsExposesContentDispositionOnPdfDownload() {
        webTestClient.get()
                .uri("http://localhost:" + localPort + "/api/v1/reports/mis-expedientes/consolidado/pdf")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_PDF)
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173")
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true")
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, exposed -> {
                    assertThat(exposed).contains("Content-Disposition");
                    assertThat(exposed).contains("X-Correlation-Id");
                })
                .expectHeader().value(HttpHeaders.CONTENT_DISPOSITION, cd ->
                        assertThat(cd).contains("consolidado-beneficiario.pdf"));
    }

    @Test
    @DisplayName("Actuator expone salud mínima operativa sin detalles internos y bloquea info/env/beans públicos")
    void actuatorDoesNotLeakInternalDetailsOrEnvPublicly() {
        // Health público mínimo para Docker / infraestructura
        webTestClient.get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP")
                .jsonPath("$.components").doesNotExist()
                .jsonPath("$.details").doesNotExist();

        webTestClient.get()
                .uri("/actuator/health/liveness")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP");

        webTestClient.get()
                .uri("/actuator/health/readiness")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP");

        // /actuator/info, /actuator/env, /actuator/beans y /actuator/gateway/routes sin token -> 401
        webTestClient.get().uri("/actuator/info").exchange().expectStatus().isUnauthorized();
        webTestClient.get().uri("/actuator/env").exchange().expectStatus().isUnauthorized();
        webTestClient.get().uri("/actuator/beans").exchange().expectStatus().isUnauthorized();
        webTestClient.get().uri("/actuator/gateway/routes").exchange().expectStatus().isUnauthorized();

        // Con JWT: /actuator/info no expone env, os ni java; /actuator/env y /beans no están expuestos (404)
        webTestClient.get()
                .uri("/actuator/info")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class).value(body -> assertThat(body).isEqualTo("{}"));

        webTestClient.get()
                .uri("/actuator/env")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isNotFound();

        webTestClient.get()
                .uri("/actuator/gateway/routes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isNotFound();
    }
}
