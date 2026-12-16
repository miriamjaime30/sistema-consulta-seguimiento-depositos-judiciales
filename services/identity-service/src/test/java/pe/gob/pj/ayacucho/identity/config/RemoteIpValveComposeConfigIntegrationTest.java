package pe.gob.pj.ayacucho.identity.config;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.catalina.Valve;
import org.apache.catalina.valves.RemoteIpValve;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.web.embedded.EmbeddedWebServerFactoryCustomizerAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A3: comprueba con Tomcat embebido real que la IP del cliente que ve identity-service
 * ({@code HttpServletRequest#getRemoteAddr()}) sale de {@code X-Real-IP} solo cuando el par TCP es el gateway.
 *
 * <p>La configuración no se copia a mano: se leen las variables de entorno de {@code identity-service} en
 * {@code deploy/demo/compose.demo.yaml} (las que no dependen de {@code ${...}}), se inyectan como variables de
 * entorno de Spring y se cargan {@code application.yml} y {@code application-prod.yml} de {@code src/main/resources}.
 * Solo se sustituyen el puerto (aleatorio) y, en el caso "par de confianza", el patrón de proxies internos, porque el
 * cliente de prueba conecta desde 127.0.0.1 y no desde la IP del gateway.</p>
 *
 * <p>El contexto solo contiene el servidor web embebido y un servlet que devuelve {@code getRemoteAddr()}: no arranca
 * base de datos, Redis, RabbitMQ ni seguridad, y no conecta con ningún servicio local.</p>
 */
@DisplayName("Identity: RemoteIpValve con la configuración de compose.demo.yaml (A3)")
class RemoteIpValveComposeConfigIntegrationTest {

    private static final Path COMPOSE = Path.of("..", "..", "deploy", "demo", "compose.demo.yaml");
    private static final String CLIENT_IP = "198.51.100.20";
    private static final String SPOOFED_IP = "203.0.113.66";

    private static Map<String, Object> composeEnvironment;
    private static String gatewayAppIp;
    private static List<String> otherStaticIps;

    private ConfigurableApplicationContext context;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void readCompose() throws IOException {
        assertThat(COMPOSE).as("compose.demo.yaml relativo al módulo").isRegularFile();
        Map<String, Object> root;
        try (InputStream in = Files.newInputStream(COMPOSE)) {
            root = new Yaml().load(in);
        }
        Map<String, Object> services = (Map<String, Object>) root.get("services");
        Map<String, Object> env = (Map<String, Object>)
                ((Map<String, Object>) services.get("identity-service")).get("environment");
        composeEnvironment = new LinkedHashMap<>();
        env.forEach((name, value) -> {
            String text = String.valueOf(value);
            if (!text.contains("${")) { // las interpoladas por Compose (.env) no afectan al servidor web
                composeEnvironment.put(name, text);
            }
        });
        // El ancla x-backend-env (<<:) se ha fusionado: prueba de que se lee el entorno completo del servicio.
        assertThat(composeEnvironment).containsKey("SPRING_CONFIG_IMPORT").containsEntry("SPRING_PROFILES_ACTIVE", "prod");

        Map<String, Object> gatewayNets = (Map<String, Object>)
                ((Map<String, Object>) services.get("api-gateway")).get("networks");
        gatewayAppIp = String.valueOf(((Map<String, Object>) gatewayNets.get("app")).get("ipv4_address"));
        otherStaticIps = new ArrayList<>();
        services.forEach((name, svc) -> {
            Object nets = ((Map<String, Object>) svc).get("networks");
            if (nets instanceof Map<?, ?> netMap) {
                netMap.forEach((net, opts) -> {
                    if (opts instanceof Map<?, ?> o && o.get("ipv4_address") != null
                            && !(name.equals("api-gateway") && net.equals("app"))) {
                        otherStaticIps.add(String.valueOf(o.get("ipv4_address")));
                    }
                });
            }
        });
    }

    @AfterEach
    void close() {
        if (context != null) {
            context.close();
        }
    }

    private ServletWebServerApplicationContext start(String... overrides) {
        List<String> args = new ArrayList<>(List.of(
                "--server.port=0",
                "--spring.config.location=file:src/main/resources/"));
        args.addAll(List.of(overrides));
        // El entorno de Compose se añade ANTES de procesar la configuración, como las variables de entorno reales:
        // así también decide el perfil activo (SPRING_PROFILES_ACTIVE) y spring.config.import.
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addAfter(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource("compose-systemEnvironment", composeEnvironment));
        context = new SpringApplicationBuilder(RemoteAddrEchoApplication.class)
                .web(WebApplicationType.SERVLET)
                .environment(environment)
                .run(args.toArray(String[]::new));
        return (ServletWebServerApplicationContext) context;
    }

    private String remoteAddrSeenByIdentity(ServletWebServerApplicationContext ctx, String... realIpHeaders)
            throws IOException, InterruptedException {
        int port = ctx.getWebServer().getPort();
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/remote-addr"));
        for (String value : realIpHeaders) {
            request.header("X-Real-IP", value);
        }
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    private static RemoteIpValve remoteIpValve(ConfigurableApplicationContext ctx) {
        TomcatServletWebServerFactory factory = ctx.getBean(TomcatServletWebServerFactory.class);
        List<RemoteIpValve> valves = new ArrayList<>();
        for (Valve valve : factory.getEngineValves()) {
            if (valve instanceof RemoteIpValve remoteIp) {
                valves.add(remoteIp);
            }
        }
        assertThat(valves).as("RemoteIpValve instalado una sola vez").hasSize(1);
        return valves.get(0);
    }

    @Test
    @DisplayName("Configuración efectiva = Compose: cabecera X-Real-IP y solo la IP del gateway como proxy")
    void effectiveConfigurationMatchesCompose() {
        ServletWebServerApplicationContext ctx = start();

        assertThat(ctx.getEnvironment().getActiveProfiles()).containsExactly("prod");
        assertThat(ctx.getEnvironment().getProperty("server.forward-headers-strategy")).isEqualTo("native");

        RemoteIpValve valve = remoteIpValve(ctx);
        assertThat(valve.getRemoteIpHeader()).isEqualToIgnoringCase("X-Real-IP");
        assertThat(valve.getInternalProxies()).isEqualTo("172\\.30\\.20\\.2");
        assertThat(valve.getTrustedProxies()).as("sin proxies de confianza adicionales").isNull();

        Pattern internal = Pattern.compile(valve.getInternalProxies());
        assertThat(internal.matcher(gatewayAppIp).matches()).as("coincide con la IP fija del gateway en app").isTrue();
        assertThat(otherStaticIps).as("no coincide con ninguna otra IP fija de Compose").isNotEmpty()
                .noneMatch(ip -> internal.matcher(ip).matches());
        assertThat(List.of("172.30.20.9", "172.30.20.12", "172.30.20.21", "127.0.0.1", "10.0.0.2"))
                .as("ni con IP dinámicas de app ni con otras").noneMatch(ip -> internal.matcher(ip).matches());
    }

    @Test
    @DisplayName("Par NO confiable (configuración exacta de Compose): getRemoteAddr() es la IP real del par")
    void untrustedPeerKeepsRealPeerAddress() throws Exception {
        ServletWebServerApplicationContext ctx = start();

        assertThat(remoteAddrSeenByIdentity(ctx, SPOOFED_IP)).isEqualTo("127.0.0.1");
        assertThat(remoteAddrSeenByIdentity(ctx, SPOOFED_IP + ", " + CLIENT_IP)).isEqualTo("127.0.0.1");
        assertThat(remoteAddrSeenByIdentity(ctx, SPOOFED_IP, CLIENT_IP)).isEqualTo("127.0.0.1");
        assertThat(remoteAddrSeenByIdentity(ctx)).isEqualTo("127.0.0.1");
    }

    @Test
    @DisplayName("Par de confianza (el gateway): getRemoteAddr() es X-Real-IP")
    void trustedPeerUsesRealIpHeader() throws Exception {
        ServletWebServerApplicationContext ctx = start("--server.tomcat.remoteip.internal-proxies=127\\.0\\.0\\.1");

        assertThat(remoteIpValve(ctx).getRemoteIpHeader()).isEqualToIgnoringCase("X-Real-IP");
        assertThat(remoteAddrSeenByIdentity(ctx, CLIENT_IP)).isEqualTo(CLIENT_IP);
        assertThat(remoteAddrSeenByIdentity(ctx)).as("sin cabecera: el par").isEqualTo("127.0.0.1");
    }

    @Test
    @DisplayName("Valores múltiples desde el gateway: el valor inyectado a la izquierda nunca se usa")
    void multiValueHeadersCannotInjectArbitraryIp() throws Exception {
        ServletWebServerApplicationContext ctx = start("--server.tomcat.remoteip.internal-proxies=127\\.0\\.0\\.1");

        // Lista separada por comas: se toma el valor más a la derecha que no es proxy interno.
        assertThat(remoteAddrSeenByIdentity(ctx, SPOOFED_IP + ", " + CLIENT_IP)).isEqualTo(CLIENT_IP);
        // Cabecera repetida: Tomcat concatena las apariciones y aplica la misma regla.
        assertThat(remoteAddrSeenByIdentity(ctx, SPOOFED_IP, CLIENT_IP)).isEqualTo(CLIENT_IP);
        // Valor no IP: no se usa como dirección inyectada.
        assertThat(remoteAddrSeenByIdentity(ctx, "no-es-ip, " + CLIENT_IP)).isEqualTo(CLIENT_IP);
    }

    /** Contexto mínimo: solo el servidor web embebido (con los personalizadores de server.*) y un servlet. */
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class,
            EmbeddedWebServerFactoryCustomizerAutoConfiguration.class})
    static class RemoteAddrEchoApplication {

        @Bean
        ServletRegistrationBean<HttpServlet> remoteAddrServlet() {
            return new ServletRegistrationBean<>(new HttpServlet() {
                @Override
                protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
                    resp.setContentType("text/plain");
                    resp.getWriter().write(req.getRemoteAddr());
                }
            }, "/remote-addr");
        }
    }
}
