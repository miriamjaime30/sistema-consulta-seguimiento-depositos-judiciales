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

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class GatewayRoutingAndSecurityIntegrationTest {

    private static final JwtTestHelper jwtHelper = new JwtTestHelper();

    private static MockWebServer identityServer;
    private static MockWebServer judicialServer;
    private static MockWebServer reportsServer;

    private static String adminJwt;
    private static String beneficiaryJwt;
    private static String invalidSignatureJwt;

    @Autowired
    private WebTestClient webTestClient;

    @BeforeAll
    static void setUpAll() throws IOException {
        adminJwt = jwtHelper.generateValidToken(
                "22222222-2222-4222-8222-222222222222",
                List.of("ADMINISTRADOR"),
                List.of("AUDITORIA_IDENTITY_CONSULTAR", "USUARIO_CREAR"));

        beneficiaryJwt = jwtHelper.generateValidToken(
                "55555555-5555-4555-8555-555555555555",
                List.of("BENEFICIARIO"),
                List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR", "BENEFICIARIO_DEPOSITO_CONSULTAR",
                        "REPORTE_PROPIO_CONSULTAR", "CONSTANCIA_SOLICITAR"));

        invalidSignatureJwt = jwtHelper.generateInvalidSignatureToken("55555555-5555-4555-8555-555555555555");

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
                if ("/api/v1/auth/password-recovery/request".equals(path) && "POST".equalsIgnoreCase(request.getMethod())) {
                    String body = request.getBody().readUtf8();
                    if (body.contains("invalido")) {
                        return new MockResponse()
                                .setResponseCode(400)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"status\":400,\"title\":\"Solicitud inválida\",\"detail\":\"El campo correo debe ser un correo válido\"}");
                    }
                    return new MockResponse()
                            .setResponseCode(202)
                            .setHeader("Content-Type", "application/json")
                            .setBody("{\"mensaje\":\"Si el correo electrónico se encuentra registrado y activo, recibirá instrucciones.\"}");
                }
                if ("/api/v1/auth/password-recovery/confirm".equals(path) && "POST".equalsIgnoreCase(request.getMethod())) {
                    String body = request.getBody().readUtf8();
                    if (body.contains("token-expirado")) {
                        return new MockResponse()
                                .setResponseCode(422)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"status\":422,\"title\":\"Token inválido o expirado\"}");
                    }
                    return new MockResponse().setResponseCode(204);
                }
                if ("/api/v1/auth/change-password".equals(path) && "POST".equalsIgnoreCase(request.getMethod())) {
                    return new MockResponse().setResponseCode(204);
                }
                if (path != null && path.startsWith("/api/v1/audit/")) {
                    return new MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setBody("{\"content\":[],\"totalElements\":0}");
                }
                if (path != null && (path.startsWith("/api/v1/users") || path.startsWith("/api/v1/roles") || path.startsWith("/api/v1/permissions"))) {
                    return new MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setBody("{\"ok\":true}");
                }
                return new MockResponse().setResponseCode(404);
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
    @DisplayName("Recuperación pública POST /password-recovery/request y /confirm pasan sin JWT hacia identity-service")
    void publicPasswordRecoveryPostRoutesPassWithoutJwtAndPreserveDownstreamValidation() throws InterruptedException {
        drain(identityServer);

        // Request válido -> 202 Accepted desde identity-service
        webTestClient.post()
                .uri("/api/v1/auth/password-recovery/request")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-User-Id", "spoofed-ignored")
                .bodyValue("{\"correo\":\"fixture-user-012@example.test\"}")
                .exchange()
                .expectStatus().isAccepted()
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.mensaje").isNotEmpty();

        RecordedRequest reqRequest = takeForPath(identityServer, "/api/v1/auth/password-recovery/request");
        assertThat(reqRequest).isNotNull();
        assertThat(reqRequest.getMethod()).isEqualTo("POST");
        assertThat(reqRequest.getHeader("X-User-Id")).isNull();

        // Confirmación válida -> 204 No Content desde identity-service
        webTestClient.post()
                .uri("/api/v1/auth/password-recovery/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"token\":\"tok-valido\",\"nuevaPassword\":\"NuevaClave2026!\"}")
                .exchange()
                .expectStatus().isNoContent();

        RecordedRequest reqConfirm = takeForPath(identityServer, "/api/v1/auth/password-recovery/confirm");
        assertThat(reqConfirm).isNotNull();
        assertThat(reqConfirm.getMethod()).isEqualTo("POST");

        // Error interno de validación downstream se preserva sin confundir acceso público con validez de payload
        webTestClient.post()
                .uri("/api/v1/auth/password-recovery/request")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"correo\":\"invalido\"}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON);

        webTestClient.post()
                .uri("/api/v1/auth/password-recovery/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"token\":\"token-expirado\",\"nuevaPassword\":\"NuevaClave2026!\"}")
                .exchange()
                .expectStatus().isEqualTo(422)
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @Test
    @DisplayName("GET en recuperación y rutas privadas IAM (change-password, audit, users, roles, permissions) exigen JWT válido")
    void protectedIdentityRoutesAndNonPostRecoveryRequireJwt() throws InterruptedException {
        drain(identityServer);

        webTestClient.get()
                .uri("/api/v1/auth/password-recovery/request")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON);

        webTestClient.post()
                .uri("/api/v1/auth/change-password")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"currentPassword\":\"A\",\"newPassword\":\"B\"}")
                .exchange()
                .expectStatus().isUnauthorized();

        webTestClient.get()
                .uri("/api/v1/audit/events")
                .exchange()
                .expectStatus().isUnauthorized();

        webTestClient.get()
                .uri("/api/v1/users")
                .exchange()
                .expectStatus().isUnauthorized();

        webTestClient.get()
                .uri("/api/v1/roles")
                .exchange()
                .expectStatus().isUnauthorized();

        webTestClient.get()
                .uri("/api/v1/permissions")
                .exchange()
                .expectStatus().isUnauthorized();

        assertThat(identityServer.takeRequest(50, TimeUnit.MILLISECONDS)).isNull();

        // change-password autenticado sí llega a identity-service
        webTestClient.post()
                .uri("/api/v1/auth/change-password")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + beneficiaryJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"currentPassword\":\"Old123!\",\"newPassword\":\"New123456!\"}")
                .exchange()
                .expectStatus().isNoContent();

        RecordedRequest changeReq = takeForPath(identityServer, "/api/v1/auth/change-password");
        assertThat(changeReq).isNotNull();
        assertThat(changeReq.getHeader(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer " + beneficiaryJwt);
    }

    @Test
    @DisplayName("Ruta /api/v1/audit/** enruta hacia identity-service con JWT y rechaza token inválido")
    void auditRouteForwardsToIdentityWithJwtAndRejectsInvalidToken() throws InterruptedException {
        drain(identityServer);

        webTestClient.get()
                .uri("/api/v1/audit/events?operacion=LOGIN&page=0&size=20")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + invalidSignatureJwt)
                .exchange()
                .expectStatus().isUnauthorized();

        webTestClient.get()
                .uri("/api/v1/audit/events?operacion=LOGIN&page=0&size=20")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                .header("X-Roles", "FAKE_ROLE")
                .header("X-Diagnostic-Key", "bad")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(0);

        RecordedRequest req = takeForPath(identityServer, "/api/v1/audit/events");
        assertThat(req).isNotNull();
        assertThat(req.getPath()).isEqualTo("/api/v1/audit/events?operacion=LOGIN&page=0&size=20");
        assertThat(req.getHeader(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer " + adminJwt);
        assertThat(req.getHeader("X-Roles")).isNull();
        assertThat(req.getHeader("X-Diagnostic-Key")).isNull();
    }

    @Test
    @DisplayName("Los 5 endpoints vigentes de /api/v1/mis-expedientes/** y /api/v1/mis-depositos/** exigen JWT y enrutan hacia judicial-service")
    void portalMisRoutesRequireAuthAndForwardToJudicialService() throws InterruptedException {
        drain(judicialServer);

        // Sin autenticación -> 401 en los cinco endpoints vigentes del portal beneficiario
        for (String protectedUri : List.of(
                "/api/v1/mis-expedientes",
                "/api/v1/mis-expedientes/101",
                "/api/v1/mis-depositos",
                "/api/v1/mis-depositos/500",
                "/api/v1/mis-depositos/500/historial")) {
            webTestClient.get().uri(protectedUri).exchange().expectStatus().isUnauthorized();
        }
        assertThat(judicialServer.takeRequest(50, TimeUnit.MILLISECONDS)).isNull();

        // Firma inválida -> 401
        webTestClient.get()
                .uri("/api/v1/mis-expedientes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + invalidSignatureJwt)
                .exchange()
                .expectStatus().isUnauthorized();

        // 1. GET /api/v1/mis-expedientes
        judicialServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"content\":[],\"totalElements\":0}"));

        webTestClient.get()
                .uri("/api/v1/mis-expedientes?page=0&size=10")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + beneficiaryJwt)
                .header("X-User-Id", "spoofed-sub")
                .header("X-Authorities", "EXPEDIENTE_CONSULTAR")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(0);

        RecordedRequest misExpListReq = takeForPath(judicialServer, "/api/v1/mis-expedientes?page=0&size=10");
        assertThat(misExpListReq).isNotNull();
        assertThat(misExpListReq.getHeader(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer " + beneficiaryJwt);
        assertThat(misExpListReq.getHeader("X-User-Id")).isNull();
        assertThat(misExpListReq.getHeader("X-Authorities")).isNull();

        // 2. GET /api/v1/mis-expedientes/{id}
        judicialServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"idExpediente\":101}"));

        webTestClient.get()
                .uri("/api/v1/mis-expedientes/101")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + beneficiaryJwt)
                .header("X-Roles", "ADMINISTRADOR")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.idExpediente").isEqualTo(101);

        RecordedRequest misExpDetReq = takeForPath(judicialServer, "/api/v1/mis-expedientes/101");
        assertThat(misExpDetReq).isNotNull();
        assertThat(misExpDetReq.getHeader(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer " + beneficiaryJwt);
        assertThat(misExpDetReq.getHeader("X-Roles")).isNull();

        // 3. GET /api/v1/mis-depositos (reemplaza la ruta obsoleta /mis-expedientes/{id}/depositos)
        judicialServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"content\":[],\"totalElements\":0}"));

        webTestClient.get()
                .uri("/api/v1/mis-depositos?idExpediente=101&estado=PENDIENTE_PROVEIDO")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + beneficiaryJwt)
                .header("X-User-Email", "fixture-user-028@example.test")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(0);

        RecordedRequest misDepListReq = takeForPath(judicialServer, "/api/v1/mis-depositos?idExpediente=101&estado=PENDIENTE_PROVEIDO");
        assertThat(misDepListReq).isNotNull();
        assertThat(misDepListReq.getHeader(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer " + beneficiaryJwt);
        assertThat(misDepListReq.getHeader("X-User-Email")).isNull();

        // 4. GET /api/v1/mis-depositos/{id}
        judicialServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"idDeposito\":500,\"verificado\":false}"));

        webTestClient.get()
                .uri("/api/v1/mis-depositos/500")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + beneficiaryJwt)
                .header("X-Diagnostic-Key", "bad")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.idDeposito").isEqualTo(500);

        RecordedRequest misDepDetReq = takeForPath(judicialServer, "/api/v1/mis-depositos/500");
        assertThat(misDepDetReq).isNotNull();
        assertThat(misDepDetReq.getHeader(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer " + beneficiaryJwt);
        assertThat(misDepDetReq.getHeader("X-Diagnostic-Key")).isNull();

        // 5. GET /api/v1/mis-depositos/{id}/historial
        judicialServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("[]"));

        webTestClient.get()
                .uri("/api/v1/mis-depositos/500/historial")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + beneficiaryJwt)
                .header("X-Forwarded-User", "spoofed")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$").isArray();

        RecordedRequest misDepHistReq = takeForPath(judicialServer, "/api/v1/mis-depositos/500/historial");
        assertThat(misDepHistReq).isNotNull();
        assertThat(misDepHistReq.getPath()).isEqualTo("/api/v1/mis-depositos/500/historial");
        assertThat(misDepHistReq.getHeader(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer " + beneficiaryJwt);
        assertThat(misDepHistReq.getHeader("X-Forwarded-User")).isNull();
    }
}
