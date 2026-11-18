package pe.gob.pj.ayacucho.identity.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.springframework.security.test.context.support.WithMockUser;

/**
 * Pruebas de integración de seguridad para los endpoints de Spring Boot Actuator
 * (TASK-ID-12-R1, H-ID12-02, design.md §5, DT-10).
 * <p>
 * Verifica:
 * 1. Acceso anónimo permitido a los endpoints expuestos explícitamente (/actuator/health, /actuator/prometheus, /actuator/info).
 * 2. Bloqueo por Spring Security (HTTP 401 Unauthorized con RFC 7807 ProblemDetail)
 *    para cualquier endpoint bajo /actuator/* no expresamente incluido en permitAll().
 * 3. Distinción entre endpoint no expuesto por Actuator (HTTP 404 para usuario autenticado)
 *    y endpoint expuesto pero protegido por Spring Security (HTTP 401 para usuario anónimo).
 */
@SpringBootTest(properties = {
        "management.endpoints.web.exposure.include=health,prometheus,info",
        "management.endpoint.prometheus.enabled=true",
        "management.prometheus.metrics.export.enabled=true",
        "management.health.redis.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("Pruebas de Integración: Seguridad de Endpoints Spring Boot Actuator (H-ID12-02)")
class ActuatorSecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Nested
    @DisplayName("1. Endpoints públicos permitidos por SecurityConfig y expuestos por Actuator")
    class PermittedActuatorEndpointsTests {

        @Test
        @DisplayName("GET /actuator/health: acceso anónimo permitido (HTTP 200)")
        void healthEndpointIsPubliclyAccessible() throws Exception {
            mockMvc.perform(get("/actuator/health"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status", is("UP")));
        }

        @Test
        @DisplayName("GET /actuator/info: acceso anónimo permitido (HTTP 200)")
        void infoEndpointIsPubliclyAccessible() throws Exception {
            mockMvc.perform(get("/actuator/info"))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("GET /actuator/prometheus: acceso anónimo permitido (HTTP 200)")
        void prometheusEndpointIsPubliclyAccessible() throws Exception {
            mockMvc.perform(get("/actuator/prometheus"))
                    .andExpect(status().isOk());
        }

        @Test
        @WithMockUser(username = "admin_user", roles = {"ADMINISTRADOR"})
        @DisplayName("GET /actuator para usuario autenticado lista los endpoints expuestos (health, prometheus, info)")
        void discoveryListEndpoints() throws Exception {
            mockMvc.perform(get("/actuator"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$._links.health").exists())
                    .andExpect(jsonPath("$._links.info").exists())
                    .andExpect(jsonPath("$._links.prometheus").exists());
        }
    }

    @Nested
    @DisplayName("2. Endpoints no permitidos por SecurityConfig: Bloqueo de seguridad (HTTP 401 RFC 7807)")
    class BlockedBySecurityActuatorEndpointsTests {

        @Test
        @DisplayName("GET /actuator/env sin token es rechazado con HTTP 401 por Spring Security")
        void envEndpointIsProtectedBySecurity() throws Exception {
            mockMvc.perform(get("/actuator/env"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/unauthorized")))
                    .andExpect(jsonPath("$.title", is("No autenticado")))
                    .andExpect(jsonPath("$.status", is(401)))
                    .andExpect(jsonPath("$.instance", is("/actuator/env")));
        }

        @Test
        @DisplayName("GET /actuator/beans sin token es rechazado con HTTP 401 por Spring Security")
        void beansEndpointIsProtectedBySecurity() throws Exception {
            mockMvc.perform(get("/actuator/beans"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/unauthorized")))
                    .andExpect(jsonPath("$.title", is("No autenticado")))
                    .andExpect(jsonPath("$.status", is(401)))
                    .andExpect(jsonPath("$.instance", is("/actuator/beans")));
        }

        @Test
        @DisplayName("GET /actuator/configprops sin token es rechazado con HTTP 401 por Spring Security")
        void configpropsEndpointIsProtectedBySecurity() throws Exception {
            mockMvc.perform(get("/actuator/configprops"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/unauthorized")))
                    .andExpect(jsonPath("$.title", is("No autenticado")))
                    .andExpect(jsonPath("$.status", is(401)))
                    .andExpect(jsonPath("$.instance", is("/actuator/configprops")));
        }

        @Test
        @DisplayName("GET /actuator/heapdump sin token es rechazado con HTTP 401 por Spring Security")
        void heapdumpEndpointIsProtectedBySecurity() throws Exception {
            mockMvc.perform(get("/actuator/heapdump"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(401)));
        }

        @Test
        @DisplayName("GET /actuator/loggers sin token es rechazado con HTTP 401 por Spring Security")
        void loggersEndpointIsProtectedBySecurity() throws Exception {
            mockMvc.perform(get("/actuator/loggers"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(401)));
        }

        @Test
        @DisplayName("POST /actuator/shutdown sin token es rechazado con HTTP 401 por Spring Security")
        void shutdownEndpointIsProtectedBySecurity() throws Exception {
            mockMvc.perform(post("/actuator/shutdown"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(401)));
        }
    }

    @Nested
    @DisplayName("3. Distinción: Endpoints no expuestos por Actuator permanecen inaccesibles (HTTP 404 para usuario autenticado)")
    class NonExposedActuatorEndpointsTests {

        @Test
        @WithMockUser(username = "admin_user", roles = {"ADMINISTRADOR"})
        @DisplayName("GET /actuator/env para usuario autenticado retorna HTTP 404 (no expuesto por configuración de Actuator)")
        void authenticatedUserAccessingNonExposedEndpointReturns404() throws Exception {
            mockMvc.perform(get("/actuator/env"))
                    .andExpect(status().isNotFound());
        }

        @Test
        @WithMockUser(username = "admin_user", roles = {"ADMINISTRADOR"})
        @DisplayName("GET /actuator/beans para usuario autenticado retorna HTTP 404 (no expuesto por configuración de Actuator)")
        void authenticatedUserAccessingBeansReturns404() throws Exception {
            mockMvc.perform(get("/actuator/beans"))
                    .andExpect(status().isNotFound());
        }

        @Test
        @WithMockUser(username = "admin_user", roles = {"ADMINISTRADOR"})
        @DisplayName("GET /actuator/configprops para usuario autenticado retorna HTTP 404 (no expuesto por configuración de Actuator)")
        void authenticatedUserAccessingConfigpropsReturns404() throws Exception {
            mockMvc.perform(get("/actuator/configprops"))
                    .andExpect(status().isNotFound());
        }
    }
}
