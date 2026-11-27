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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import pe.gob.pj.ayacucho.gateway.testutil.JwtTestHelper;

import java.io.IOException;
import java.util.List;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@ActiveProfiles("prod")
class GatewayProdProfileActuatorIntegrationTest {

    private static final JwtTestHelper jwtHelper = new JwtTestHelper();

    private static MockWebServer identityServer;
    private static String validJwt;

    @Autowired
    private WebTestClient webTestClient;

    @BeforeAll
    static void setUpAll() throws IOException {
        validJwt = jwtHelper.generateValidToken("admin.ayacucho", List.of("ADMINISTRADOR"), List.of("USUARIO_CREAR"));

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
    }

    @AfterAll
    static void tearDownAll() {
        if (identityServer != null) {
            try {
                identityServer.shutdown();
            } catch (Exception ignored) {}
        }
    }

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("IDENTITY_SERVICE_URL", () -> "http://localhost:" + identityServer.getPort());
        registry.add("JUDICIAL_SERVICE_URL", () -> "http://localhost:" + identityServer.getPort());
        registry.add("REPORTS_SERVICE_URL", () -> "http://localhost:" + identityServer.getPort());
        registry.add("JWKS_URI", () -> "http://localhost:" + identityServer.getPort() + "/.well-known/jwks.json");
        registry.add("JWT_ISSUER_URI", () -> JwtTestHelper.DEFAULT_ISSUER);
        registry.add("CORS_ALLOWED_ORIGINS", () -> "http://localhost:3000,http://localhost:5173");
    }

    @Test
    @DisplayName("Perfil prod expone únicamente /actuator/health sin detalles y deshabilita /actuator/info")
    void prodProfileMinimizesActuatorExposure() {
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
                .uri("/actuator/info")
                .exchange()
                .expectStatus().isUnauthorized();

        webTestClient.get()
                .uri("/actuator/info")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isNotFound();

        webTestClient.get()
                .uri("/actuator/env")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .exchange()
                .expectStatus().isNotFound();
    }
}
