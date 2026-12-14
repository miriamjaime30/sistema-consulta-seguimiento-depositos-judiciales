package pe.gob.pj.ayacucho.judicial.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pruebas de integración de seguridad de Spring Boot Actuator en judicial-service
 * (M2 — Protección de endpoints Actuator).
 * <p>
 * Política verificada:
 * <ul>
 *   <li>{@code GET /actuator/health}: público; sin rol ADMINISTRADOR solo expone el estado agregado
 *       (sin {@code components} ni {@code details}); con ADMINISTRADOR expone componentes y detalles.</li>
 *   <li>{@code /actuator} (índice), {@code /actuator/info}, {@code /actuator/prometheus} y cualquier otra ruta
 *       {@code /actuator/**}: exclusivamente {@code ROLE_ADMINISTRADOR}.</li>
 *   <li>Errores en formato RFC 7807: HTTP 401 para anónimos y HTTP 403 para autenticados sin el rol.</li>
 *   <li>Endpoints no expuestos: HTTP 404 solo para ADMINISTRADOR (nunca revelados a otros perfiles).</li>
 * </ul>
 * <p>
 * Nota: {@code src/test/resources/application.yml} sustituye al {@code application.yml} principal en el classpath
 * de pruebas; por ello la configuración de Actuator se fija aquí con los mismos valores que el principal y
 * {@link MainApplicationYamlContractTests} verifica que ambos coinciden. El indicador de salud de RabbitMQ se
 * desactiva porque el perfil {@code test} (H2) no dispone de broker.
 */
@SpringBootTest(properties = {
        "management.endpoints.web.exposure.include=" + ActuatorSecurityIntegrationTest.EXPOSURE,
        "management.endpoint.health.show-details=" + ActuatorSecurityIntegrationTest.SHOW_DETAILS,
        "management.endpoint.health.show-components=" + ActuatorSecurityIntegrationTest.SHOW_COMPONENTS,
        "management.endpoint.health.roles=" + ActuatorSecurityIntegrationTest.HEALTH_ROLES,
        "management.endpoint.prometheus.enabled=true",
        "management.prometheus.metrics.export.enabled=true",
        "management.health.rabbit.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("Pruebas de Integración: Seguridad de Endpoints Spring Boot Actuator en judicial-service (M2)")
class ActuatorSecurityIntegrationTest {

    static final String EXPOSURE = "health,prometheus,info";
    static final String SHOW_DETAILS = "when-authorized";
    static final String SHOW_COMPONENTS = "when-authorized";
    static final String HEALTH_ROLES = "ADMINISTRADOR";

    private static final String UNAUTHORIZED_TYPE = "https://pj.ayacucho.gob.pe/errors/unauthorized";
    private static final String FORBIDDEN_TYPE = "https://pj.ayacucho.gob.pe/errors/forbidden";

    @Autowired
    private MockMvc mockMvc;

    private static void expectUnauthorizedProblem(ResultActions result, String path) throws Exception {
        result.andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type", is(UNAUTHORIZED_TYPE)))
                .andExpect(jsonPath("$.title", is("No autenticado")))
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.instance", is(path)));
    }

    private static void expectForbiddenProblem(ResultActions result, String path) throws Exception {
        result.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type", is(FORBIDDEN_TYPE)))
                .andExpect(jsonPath("$.title", is("Acceso denegado")))
                .andExpect(jsonPath("$.status", is(403)))
                .andExpect(jsonPath("$.instance", is(path)));
    }

    @Nested
    @DisplayName("1. /actuator/health: público por GET, detalles solo para ADMINISTRADOR")
    class HealthEndpointTests {

        @Test
        @DisplayName("GET anónimo: HTTP 200 solo con el estado, sin componentes ni detalles")
        void anonymousHealthShowsOnlyStatus() throws Exception {
            mockMvc.perform(get("/actuator/health"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status", is("UP")))
                    .andExpect(jsonPath("$.components").doesNotExist())
                    .andExpect(jsonPath("$.details").doesNotExist());
        }

        @Test
        @WithMockUser(username = "beneficiario_user", roles = {"BENEFICIARIO"})
        @DisplayName("GET con rol no administrador: HTTP 200 solo con el estado, sin componentes ni detalles")
        void nonAdminHealthShowsOnlyStatus() throws Exception {
            mockMvc.perform(get("/actuator/health"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status", is("UP")))
                    .andExpect(jsonPath("$.components").doesNotExist())
                    .andExpect(jsonPath("$.details").doesNotExist());
        }

        @Test
        @WithMockUser(username = "admin_user", roles = {"ADMINISTRADOR"})
        @DisplayName("GET con ADMINISTRADOR: HTTP 200 con componentes y detalles")
        void adminHealthShowsComponentsAndDetails() throws Exception {
            mockMvc.perform(get("/actuator/health"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status", is("UP")))
                    .andExpect(jsonPath("$.components").exists())
                    .andExpect(jsonPath("$.components.diskSpace.details").exists());
        }

        @Test
        @DisplayName("POST anónimo a /actuator/health: HTTP 401 RFC 7807 (solo GET es público)")
        void anonymousPostHealthIsRejected() throws Exception {
            expectUnauthorizedProblem(mockMvc.perform(post("/actuator/health")), "/actuator/health");
        }

        @Test
        @DisplayName("GET anónimo a un componente (/actuator/health/diskSpace): HTTP 401 RFC 7807")
        void anonymousHealthComponentIsRejected() throws Exception {
            expectUnauthorizedProblem(mockMvc.perform(get("/actuator/health/diskSpace")), "/actuator/health/diskSpace");
        }

        @Test
        @WithMockUser(username = "beneficiario_user", roles = {"BENEFICIARIO"})
        @DisplayName("GET no administrador a un componente (/actuator/health/diskSpace): HTTP 403 RFC 7807")
        void nonAdminHealthComponentIsForbidden() throws Exception {
            expectForbiddenProblem(mockMvc.perform(get("/actuator/health/diskSpace")), "/actuator/health/diskSpace");
        }

        @Test
        @WithMockUser(username = "admin_user", roles = {"ADMINISTRADOR"})
        @DisplayName("GET ADMINISTRADOR a un componente (/actuator/health/diskSpace): HTTP 200 con detalles")
        void adminHealthComponentIsAllowed() throws Exception {
            mockMvc.perform(get("/actuator/health/diskSpace"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status", is("UP")))
                    .andExpect(jsonPath("$.details").exists());
        }
    }

    @Nested
    @DisplayName("2. /actuator/info, /actuator/prometheus y /actuator: solo ADMINISTRADOR")
    class AdminOnlyEndpointsTests {

        @ParameterizedTest(name = "GET anónimo {0}: HTTP 401 RFC 7807")
        @ValueSource(strings = {"/actuator/info", "/actuator/prometheus", "/actuator"})
        void anonymousIsUnauthorized(String path) throws Exception {
            expectUnauthorizedProblem(mockMvc.perform(get(path)), path);
        }

        @ParameterizedTest(name = "GET BENEFICIARIO {0}: HTTP 403 RFC 7807")
        @ValueSource(strings = {"/actuator/info", "/actuator/prometheus", "/actuator"})
        @WithMockUser(username = "beneficiario_user", roles = {"BENEFICIARIO"})
        void nonAdminRoleIsForbidden(String path) throws Exception {
            expectForbiddenProblem(mockMvc.perform(get(path)), path);
        }

        @ParameterizedTest(name = "GET con autoridad 'ADMINISTRADOR' sin prefijo ROLE_ {0}: HTTP 403 RFC 7807")
        @ValueSource(strings = {"/actuator/info", "/actuator/prometheus", "/actuator"})
        @WithMockUser(username = "permiso_user", authorities = {"ADMINISTRADOR"})
        void authorityWithoutRolePrefixIsForbidden(String path) throws Exception {
            expectForbiddenProblem(mockMvc.perform(get(path)), path);
        }

        @Test
        @WithMockUser(username = "admin_user", roles = {"ADMINISTRADOR"})
        @DisplayName("GET ADMINISTRADOR /actuator/info: HTTP 200")
        void adminCanReadInfo() throws Exception {
            mockMvc.perform(get("/actuator/info"))
                    .andExpect(status().isOk());
        }

        @Test
        @WithMockUser(username = "admin_user", roles = {"ADMINISTRADOR"})
        @DisplayName("GET ADMINISTRADOR /actuator/prometheus: HTTP 200 con métricas JVM y OutboxMetrics")
        void adminCanScrapePrometheus() throws Exception {
            mockMvc.perform(get("/actuator/prometheus"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("jvm_memory_used_bytes")))
                    .andExpect(content().string(containsString("judicial_outbox_")));
        }

        @Test
        @WithMockUser(username = "admin_user", roles = {"ADMINISTRADOR"})
        @DisplayName("GET ADMINISTRADOR /actuator: HTTP 200 y lista health, info y prometheus")
        void adminCanListEndpoints() throws Exception {
            mockMvc.perform(get("/actuator"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$._links.health").exists())
                    .andExpect(jsonPath("$._links.info").exists())
                    .andExpect(jsonPath("$._links.prometheus").exists());
        }
    }

    @Nested
    @DisplayName("3. Endpoints no expuestos: 401 anónimo, 403 no administrador, 404 ADMINISTRADOR")
    class NonExposedEndpointsTests {

        @ParameterizedTest(name = "GET anónimo {0}: HTTP 401 RFC 7807")
        @ValueSource(strings = {"/actuator/env", "/actuator/beans", "/actuator/configprops",
                "/actuator/heapdump", "/actuator/loggers"})
        void anonymousIsUnauthorized(String path) throws Exception {
            expectUnauthorizedProblem(mockMvc.perform(get(path)), path);
        }

        @Test
        @DisplayName("POST anónimo /actuator/shutdown: HTTP 401 RFC 7807")
        void anonymousShutdownIsUnauthorized() throws Exception {
            expectUnauthorizedProblem(mockMvc.perform(post("/actuator/shutdown")), "/actuator/shutdown");
        }

        @ParameterizedTest(name = "GET BENEFICIARIO {0}: HTTP 403 RFC 7807")
        @ValueSource(strings = {"/actuator/env", "/actuator/beans", "/actuator/configprops"})
        @WithMockUser(username = "beneficiario_user", roles = {"BENEFICIARIO"})
        void nonAdminIsForbidden(String path) throws Exception {
            expectForbiddenProblem(mockMvc.perform(get(path)), path);
        }

        @ParameterizedTest(name = "GET ADMINISTRADOR {0}: HTTP 404 RFC 7807 (no expuesto por Actuator)")
        @ValueSource(strings = {"/actuator/env", "/actuator/beans", "/actuator/configprops"})
        @WithMockUser(username = "admin_user", roles = {"ADMINISTRADOR"})
        void adminGetsNotFound(String path) throws Exception {
            expectNotFoundProblem(mockMvc.perform(get(path)), path);
        }

        @Test
        @WithMockUser(username = "beneficiario_user", roles = {"BENEFICIARIO"})
        @DisplayName("GET autenticado a una ruta inexistente fuera de Actuator: HTTP 404 RFC 7807 (no 500)")
        void unknownApplicationRouteReturnsNotFound() throws Exception {
            expectNotFoundProblem(mockMvc.perform(get("/api/v1/ruta-inexistente")), "/api/v1/ruta-inexistente");
        }

        private void expectNotFoundProblem(ResultActions result, String path) throws Exception {
            result.andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/not-found")))
                    .andExpect(jsonPath("$.title", is("Recurso no encontrado")))
                    .andExpect(jsonPath("$.status", is(404)))
                    .andExpect(jsonPath("$.instance", is(path)))
                    .andExpect(jsonPath("$.detail", is("El recurso solicitado no existe.")));
        }
    }

    @Nested
    @DisplayName("4. Contrato: application.yml principal declara la misma política Actuator")
    class MainApplicationYamlContractTests {

        @Test
        @DisplayName("src/main/resources/application.yml coincide con la configuración Actuator verificada")
        void mainApplicationYamlMatchesVerifiedPolicy() throws Exception {
            List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                    .load("main-application", new FileSystemResource("src/main/resources/application.yml"));
            assertThat(sources).isNotEmpty();
            PropertySource<?> main = sources.get(0);

            assertThat(String.valueOf(main.getProperty("management.endpoints.web.exposure.include"))).isEqualTo(EXPOSURE);
            assertThat(String.valueOf(main.getProperty("management.endpoint.health.show-details"))).isEqualTo(SHOW_DETAILS);
            assertThat(String.valueOf(main.getProperty("management.endpoint.health.show-components"))).isEqualTo(SHOW_COMPONENTS);
            assertThat(String.valueOf(main.getProperty("management.endpoint.health.roles"))).isEqualTo(HEALTH_ROLES);
        }
    }
}
