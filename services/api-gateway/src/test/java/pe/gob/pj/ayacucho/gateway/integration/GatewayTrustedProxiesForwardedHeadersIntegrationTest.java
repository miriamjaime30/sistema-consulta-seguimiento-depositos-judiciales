package pe.gob.pj.ayacucho.gateway.integration;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import pe.gob.pj.ayacucho.gateway.testutil.JwtTestHelper;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CVE-2025-41235: Spring Cloud Gateway solo propaga X-Forwarded-For / Forwarded cuando la conexión entrante procede
 * de un proxy listado en {@code spring.cloud.gateway.server.webflux.trusted-proxies}. Además (SCG 5.0.5,
 * {@code XForwardedHeadersFilter#filter}), de la lista X-Forwarded-For solo conserva las entradas que también
 * coinciden con ese patrón: la IP pública del cliente NO llega por X-Forwarded-For. Por eso la IP original viaja
 * en {@code X-Real-IP}, que Caddy fija siempre con la IP del par TCP y el gateway reenvía sin cambios; identity la
 * lee con {@code server.tomcat.remoteip.remote-ip-header=X-Real-IP} confiando solo en la IP del gateway.
 * El cliente de pruebas conecta desde 127.0.0.1, que hace de "Caddy" o de cliente no confiable según el caso.
 * A2: el gateway solo reenvía X-Real-IP si el par TCP está en {@code app.security.real-ip.trusted-proxies}
 * (Compose: {@code APP_SECURITY_REALIP_TRUSTEDPROXIES}, la IP fija de Caddy); de cualquier otro par la elimina.
 */
@DisplayName("Gateway: cabeceras de reenvío con trusted-proxies (CVE-2025-41235) y X-Real-IP")
class GatewayTrustedProxiesForwardedHeadersIntegrationTest {

    private static final String SPOOFED_IP = "203.0.113.7";
    private static final String CLIENT_IP_SET_BY_CADDY = "198.51.100.20";

    private static MockWebServer identityServer;

    @BeforeAll
    static void startDownstream() throws IOException {
        identityServer = new MockWebServer();
        identityServer.start();
    }

    @AfterAll
    static void stopDownstream() throws IOException {
        identityServer.shutdown();
    }

    static void downstreamProperties(DynamicPropertyRegistry registry) {
        registry.add("IDENTITY_SERVICE_URL", () -> "http://localhost:" + identityServer.getPort());
        registry.add("JUDICIAL_SERVICE_URL", () -> "http://localhost:" + identityServer.getPort());
        registry.add("REPORTS_SERVICE_URL", () -> "http://localhost:" + identityServer.getPort());
        registry.add("JWKS_URI", () -> "http://localhost:" + identityServer.getPort() + "/.well-known/jwks.json");
        registry.add("JWT_ISSUER_URI", () -> JwtTestHelper.DEFAULT_ISSUER);
        registry.add("CORS_ALLOWED_ORIGINS", () -> "http://localhost:3000");
    }

    /** Envía un login público con un X-Forwarded-For dado y devuelve la petición recibida por identity. */
    static RecordedRequest loginThroughGateway(WebTestClient client, String forwardedFor) throws InterruptedException {
        while (identityServer.takeRequest(20, TimeUnit.MILLISECONDS) != null) {
            // vaciar peticiones de otros casos
        }
        identityServer.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json").setBody("{\"ok\":true}"));
        client.post().uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Forwarded-For", forwardedFor)
                .header("Forwarded", "for=" + forwardedFor)
                .bodyValue("{\"username\":\"u\",\"password\":\"p\"}")
                .exchange()
                .expectStatus().isOk();
        RecordedRequest received = identityServer.takeRequest(5, TimeUnit.SECONDS);
        assertThat(received).as("identity debe recibir la petición").isNotNull();
        assertThat(received.getPath()).as("el prefijo /api/v1 se conserva").isEqualTo("/api/v1/auth/login");
        return received;
    }

    /** Envía un login con X-Real-IP y devuelve la petición recibida por identity. */
    static RecordedRequest loginWithRealIp(WebTestClient client, String realIp) throws InterruptedException {
        while (identityServer.takeRequest(20, TimeUnit.MILLISECONDS) != null) {
            // vaciar
        }
        identityServer.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json").setBody("{\"ok\":true}"));
        client.post().uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Real-IP", realIp)
                .bodyValue("{\"username\":\"u\",\"password\":\"p\"}")
                .exchange()
                .expectStatus().isOk();
        RecordedRequest received = identityServer.takeRequest(5, TimeUnit.SECONDS);
        assertThat(received).isNotNull();
        return received;
    }

    /** Simula la variable de entorno de Compose tal cual (mayúsculas, sin guiones). Boot solo aplica el mapeo
     *  de variables de entorno a fuentes llamadas systemEnvironment o terminadas en -systemEnvironment. */
    static class ComposeRealIpEnvironment implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext context) {
            context.getEnvironment().getPropertySources().addAfter(
                    StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME,
                    new SystemEnvironmentPropertySource("compose-systemEnvironment",
                            Map.<String, Object>of("APP_SECURITY_REALIP_TRUSTEDPROXIES", "127.0.0.1")));
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @AutoConfigureWebTestClient
    @DisplayName("Sin trusted-proxies (valor por defecto)")
    class WithoutTrustedProxies {

        @Autowired
        WebTestClient client;

        @DynamicPropertySource
        static void props(DynamicPropertyRegistry registry) {
            downstreamProperties(registry);
        }

        @Test
        @DisplayName("Un X-Forwarded-For falsificado no llega a identity")
        void spoofedForwardedForIsNotPropagated() throws InterruptedException {
            RecordedRequest received = loginThroughGateway(client, SPOOFED_IP);

            assertThat(String.valueOf(received.getHeader("X-Forwarded-For"))).doesNotContain(SPOOFED_IP);
            assertThat(String.valueOf(received.getHeader("Forwarded"))).doesNotContain(SPOOFED_IP);
        }

        @Test
        @DisplayName("Sin proxy de borde configurado, X-Real-IP se elimina siempre (A2)")
        void realIpIsStrippedWhenNoEdgeProxyConfigured() throws InterruptedException {
            RecordedRequest received = loginWithRealIp(client, SPOOFED_IP);

            assertThat(received.getHeader("X-Real-IP")).isNull();
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @AutoConfigureWebTestClient
    @DisplayName("Con trusted-proxies que NO incluye al par (proxy no confiable)")
    class UntrustedPeer {

        @Autowired
        WebTestClient client;

        @DynamicPropertySource
        static void props(DynamicPropertyRegistry registry) {
            downstreamProperties(registry);
            registry.add("spring.cloud.gateway.server.webflux.trusted-proxies", () -> "172\\.30\\.10\\.2");
            // Proxy de borde de Compose (Caddy): el cliente de pruebas (127.0.0.1) no lo es.
            registry.add("app.security.real-ip.trusted-proxies", () -> "172.30.10.2");
        }

        @Test
        @DisplayName("Un X-Forwarded-For desde un par no confiable no llega a identity")
        void spoofedForwardedForFromUntrustedPeerIsNotPropagated() throws InterruptedException {
            RecordedRequest received = loginThroughGateway(client, SPOOFED_IP);

            assertThat(String.valueOf(received.getHeader("X-Forwarded-For"))).doesNotContain(SPOOFED_IP);
            assertThat(String.valueOf(received.getHeader("Forwarded"))).doesNotContain(SPOOFED_IP);
        }

        @Test
        @DisplayName("X-Real-IP de un par que no es Caddy (otro contenedor, el host) se elimina (A2)")
        void realIpFromNonEdgePeerIsStripped() throws InterruptedException {
            RecordedRequest received = loginWithRealIp(client, SPOOFED_IP);

            assertThat(received.getHeader("X-Real-IP")).isNull();
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @AutoConfigureWebTestClient
    @ContextConfiguration(initializers = ComposeRealIpEnvironment.class)
    @DisplayName("Con trusted-proxies que incluye al par (Caddy) y APP_SECURITY_REALIP_TRUSTEDPROXIES = par")
    class TrustedPeer {

        @Autowired
        WebTestClient client;

        @DynamicPropertySource
        static void props(DynamicPropertyRegistry registry) {
            downstreamProperties(registry);
            registry.add("spring.cloud.gateway.server.webflux.trusted-proxies", () -> "127\\.0\\.0\\.1");
        }

        @Test
        @DisplayName("Desde un proxy de confianza solo se conservan entradas de confianza: la IP pública del cliente se descarta")
        void forwardedForKeepsOnlyTrustedEntries() throws InterruptedException {
            RecordedRequest received = loginThroughGateway(client, CLIENT_IP_SET_BY_CADDY);

            String forwardedFor = received.getHeader("X-Forwarded-For");
            assertThat(forwardedFor).isNotNull();
            assertThat(forwardedFor.replace(" ", "")).isEqualTo("127.0.0.1").doesNotContain(CLIENT_IP_SET_BY_CADDY);
        }

        @Test
        @DisplayName("X-Real-IP fijada por Caddy llega intacta a identity (fuente de la IP original)")
        void realIpHeaderIsForwardedUnchanged() throws InterruptedException {
            while (identityServer.takeRequest(20, TimeUnit.MILLISECONDS) != null) {
                // vaciar
            }
            identityServer.enqueue(new MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/json").setBody("{\"ok\":true}"));
            client.post().uri("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Real-IP", CLIENT_IP_SET_BY_CADDY)
                    .bodyValue("{\"username\":\"u\",\"password\":\"p\"}")
                    .exchange()
                    .expectStatus().isOk();
            RecordedRequest received = identityServer.takeRequest(5, TimeUnit.SECONDS);
            assertThat(received).isNotNull();
            assertThat(received.getHeader("X-Real-IP")).isEqualTo(CLIENT_IP_SET_BY_CADDY);
        }
    }
}
