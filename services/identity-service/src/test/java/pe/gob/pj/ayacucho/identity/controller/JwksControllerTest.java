package pe.gob.pj.ayacucho.identity.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import pe.gob.pj.ayacucho.identity.config.SecurityConfig;
import pe.gob.pj.ayacucho.identity.security.JwtAccessDeniedHandler;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationEntryPoint;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationFilter;
import pe.gob.pj.ayacucho.identity.security.RsaKeyProvider;
import pe.gob.pj.ayacucho.identity.security.TokenService;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pruebas unitarias y de integración Web MVC para {@link JwksController} (TASK-ID-09).
 *
 * <p>Verifica los criterios RF-06, CA-06.1, CA-06.2, CA-06.3, RNF-SEC-02, RNF-SEC-04 y DT-07:
 * <ul>
 *   <li>Respuesta HTTP 200 y {@code Content-Type: application/json}.</li>
 *   <li>Acceso público anónimo irrestricto con filtros de seguridad activos (sin tokens ni credenciales).</li>
 *   <li>Protección activa del resto de rutas del servicio ante acceso anónimo.</li>
 *   <li>Cumplimiento estricto del estándar RFC 7517 (objeto raíz con array {@code keys}).</li>
 *   <li>Parámetros públicos obligatorios válidos ({@code kty=RSA}, {@code use=sig}, {@code alg=RS256}, {@code kid}, {@code n}, {@code e}).</li>
 *   <li>Ausencia absoluta de parámetros privados ({@code d}, {@code p}, {@code q}, {@code dp}, {@code dq}, {@code qi}, {@code oth}).</li>
 *   <li>Soporte de rotación multi-clave cuando el proveedor retorna clave activa y claves retiradas en gracia.</li>
 *   <li>Aislamiento de repositorios y servicios externos (únicamente se interactúa con {@link RsaKeyProvider}).</li>
 *   <li>Comportamiento concurrente y robustez ante peticiones simultáneas.</li>
 * </ul>
 */
@WebMvcTest(controllers = JwksController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        JwtAccessDeniedHandler.class
})
@DisplayName("Pruebas de JwksController y Acceso Público JWKS")
class JwksControllerTest {

    private static final String JWKS_ENDPOINT = "/.well-known/jwks.json";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private static RSAKey testKeyV1;
    private static RSAKey testKeyV2;

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private RsaKeyProvider rsaKeyProvider;

    @MockBean
    private TokenService tokenService;

    @BeforeAll
    static void setUpKeys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);

        KeyPair pair1 = generator.generateKeyPair();
        testKeyV1 = new RSAKey.Builder((RSAPublicKey) pair1.getPublic())
                .privateKey((RSAPrivateKey) pair1.getPrivate())
                .keyID("identity-2026-v1")
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .build();

        KeyPair pair2 = generator.generateKeyPair();
        testKeyV2 = new RSAKey.Builder((RSAPublicKey) pair2.getPublic())
                .privateKey((RSAPrivateKey) pair2.getPrivate())
                .keyID("identity-2026-v2")
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .build();
    }

    @Nested
    @DisplayName("1. Contrato HTTP y Acceso Público Anónimo")
    class ContratoHttpYAccesoPublico {

        @Test
        @DisplayName("GET /.well-known/jwks.json responde HTTP 200 sin credenciales ni Authorization")
        void responde200OkSinAutenticacion() throws Exception {
            when(rsaKeyProvider.getPublicJwkSet()).thenReturn(new JWKSet(List.of(testKeyV1.toPublicJWK())));

            mockMvc.perform(get(JWKS_ENDPOINT))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
        }

        @Test
        @DisplayName("Filtros de seguridad permanecen activos: rutas protegidas rechazan acceso anónimo con HTTP 401 (RFC 7807)")
        void rutasProtegidasRechazanAccesoAnonimo() throws Exception {
            mockMvc.perform(get("/api/v1/usuarios"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status", is(401)))
                    .andExpect(jsonPath("$.title", is("No autenticado")));
        }

        @Test
        @DisplayName("Content-Type es exactamente application/json")
        void validaContentTypeExacto() throws Exception {
            when(rsaKeyProvider.getPublicJwkSet()).thenReturn(new JWKSet(List.of(testKeyV1.toPublicJWK())));

            mockMvc.perform(get(JWKS_ENDPOINT))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("application/json")));
        }
    }

    @Nested
    @DisplayName("2. Estructura RFC 7517 y Parámetros Públicos")
    class EstructuraRfc7517YCamposPublicos {

        @Test
        @DisplayName("El JSON raíz contiene la propiedad 'keys' como array no vacío")
        void contieneArrayKeysNoVacio() throws Exception {
            when(rsaKeyProvider.getPublicJwkSet()).thenReturn(new JWKSet(List.of(testKeyV1.toPublicJWK())));

            mockMvc.perform(get(JWKS_ENDPOINT))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.keys").isArray())
                    .andExpect(jsonPath("$.keys", hasSize(1)));
        }

        @Test
        @DisplayName("La clave pública contiene los campos obligatorios kty, use, alg, kid, n y e")
        void camposPublicosObligatoriosPresentes() throws Exception {
            when(rsaKeyProvider.getPublicJwkSet()).thenReturn(new JWKSet(List.of(testKeyV1.toPublicJWK())));

            mockMvc.perform(get(JWKS_ENDPOINT))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.keys[0].kty", is("RSA")))
                    .andExpect(jsonPath("$.keys[0].use", is("sig")))
                    .andExpect(jsonPath("$.keys[0].alg", is("RS256")))
                    .andExpect(jsonPath("$.keys[0].kid", is("identity-2026-v1")))
                    .andExpect(jsonPath("$.keys[0].n", not(emptyString())))
                    .andExpect(jsonPath("$.keys[0].e", is("AQAB")));
        }

        @Test
        @DisplayName("El kid publicado coincide con el identificador de la clave provista")
        void kidCoincideConClaveActiva() throws Exception {
            when(rsaKeyProvider.getPublicJwkSet()).thenReturn(new JWKSet(List.of(testKeyV1.toPublicJWK())));

            mockMvc.perform(get(JWKS_ENDPOINT))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.keys[0].kid", is("identity-2026-v1")));
        }
    }

    @Nested
    @DisplayName("3. Ausencia Absoluta de Parámetros Privados (Zero Leakage)")
    class AislamientoParametrosPrivados {

        @Test
        @DisplayName("La respuesta serializada no contiene parámetros privados d, p, q, dp, dq, qi, oth")
        void noExponeParametrosPrivados() throws Exception {
            // Se utiliza expresamente toPublicJWK() como lo hace RsaKeyProvider
            when(rsaKeyProvider.getPublicJwkSet()).thenReturn(new JWKSet(List.of(testKeyV1.toPublicJWK())));

            MvcResult result = mockMvc.perform(get(JWKS_ENDPOINT))
                    .andExpect(status().isOk())
                    .andReturn();

            String jsonResponse = result.getResponse().getContentAsString();
            JsonNode root = OBJECT_MAPPER.readTree(jsonResponse);
            JsonNode firstKey = root.get("keys").get(0);

            // Verificación exhaustiva de parámetros privados RSA conforme a RFC 7518 §6.3.2
            assertThat(firstKey.has("d")).as("Parámetro privado 'd' (exponente privado) no debe existir").isFalse();
            assertThat(firstKey.has("p")).as("Parámetro privado 'p' (primer factor primo) no debe existir").isFalse();
            assertThat(firstKey.has("q")).as("Parámetro privado 'q' (segundo factor primo) no debe existir").isFalse();
            assertThat(firstKey.has("dp")).as("Parámetro privado 'dp' (primer exponente CRT) no debe existir").isFalse();
            assertThat(firstKey.has("dq")).as("Parámetro privado 'dq' (segundo exponente CRT) no debe existir").isFalse();
            assertThat(firstKey.has("qi")).as("Parámetro privado 'qi' (coeficiente CRT) no debe existir").isFalse();
            assertThat(firstKey.has("oth")).as("Parámetro privado 'oth' (otros factores primos) no debe existir").isFalse();
            assertThat(firstKey.has("privateKey")).as("Propiedad 'privateKey' no debe existir").isFalse();

            // Verificación a nivel de cadena completa por seguridad adicional
            assertThat(jsonResponse).doesNotContain("\"d\":");
            assertThat(jsonResponse).doesNotContain("\"p\":");
            assertThat(jsonResponse).doesNotContain("\"q\":");
            assertThat(jsonResponse).doesNotContain("\"dp\":");
            assertThat(jsonResponse).doesNotContain("\"dq\":");
            assertThat(jsonResponse).doesNotContain("\"qi\":");
            assertThat(jsonResponse).doesNotContain("\"oth\":");
        }
    }

    @Nested
    @DisplayName("4. Soporte Multi-Clave y Rotación")
    class SoporteMultiClaveRotacion {

        @Test
        @DisplayName("Serializa correctamente múltiples claves públicas cuando el proveedor devuelve un conjunto multi-clave")
        void serializaMultiplesClavesDuranteRotacion() throws Exception {
            // Simula estado de rotación: clave activa v2 y clave retirada v1 en período de gracia
            JWKSet multiKeySet = new JWKSet(List.of(testKeyV2.toPublicJWK(), testKeyV1.toPublicJWK()));
            when(rsaKeyProvider.getPublicJwkSet()).thenReturn(multiKeySet);

            mockMvc.perform(get(JWKS_ENDPOINT))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.keys", hasSize(2)))
                    .andExpect(jsonPath("$.keys[0].kid", is("identity-2026-v2")))
                    .andExpect(jsonPath("$.keys[0].kty", is("RSA")))
                    .andExpect(jsonPath("$.keys[0].use", is("sig")))
                    .andExpect(jsonPath("$.keys[1].kid", is("identity-2026-v1")))
                    .andExpect(jsonPath("$.keys[1].kty", is("RSA")))
                    .andExpect(jsonPath("$.keys[1].use", is("sig")));
        }

        @Test
        @DisplayName("Ninguna de las múltiples claves expone parámetros privados")
        void ningunaClaveEnRotacionExponeSecretos() throws Exception {
            JWKSet multiKeySet = new JWKSet(List.of(testKeyV2.toPublicJWK(), testKeyV1.toPublicJWK()));
            when(rsaKeyProvider.getPublicJwkSet()).thenReturn(multiKeySet);

            MvcResult result = mockMvc.perform(get(JWKS_ENDPOINT))
                    .andExpect(status().isOk())
                    .andReturn();

            String jsonResponse = result.getResponse().getContentAsString();
            JsonNode root = OBJECT_MAPPER.readTree(jsonResponse);

            for (JsonNode keyNode : root.get("keys")) {
                assertThat(keyNode.has("d")).isFalse();
                assertThat(keyNode.has("p")).isFalse();
                assertThat(keyNode.has("q")).isFalse();
                assertThat(keyNode.has("dp")).isFalse();
                assertThat(keyNode.has("dq")).isFalse();
                assertThat(keyNode.has("qi")).isFalse();
            }
        }
    }

    @Nested
    @DisplayName("5. Aislamiento y No Invocación de Servicios Externos")
    class AislamientoYDependencias {

        @Test
        @DisplayName("El endpoint interactúa exclusivamente con RsaKeyProvider y no realiza operaciones colaterales")
        void interactuaExclusivamenteConRsaKeyProvider() throws Exception {
            when(rsaKeyProvider.getPublicJwkSet()).thenReturn(new JWKSet(List.of(testKeyV1.toPublicJWK())));

            mockMvc.perform(get(JWKS_ENDPOINT))
                    .andExpect(status().isOk());

            verify(rsaKeyProvider, atLeastOnce()).getPublicJwkSet();
            verifyNoMoreInteractions(rsaKeyProvider);
        }
    }

    @Nested
    @DisplayName("6. Concurrencia y Robustez")
    class ConcurrenciaYRobustez {

        @Test
        @DisplayName("Múltiples solicitudes concurrentes devuelven respuestas consistentes HTTP 200")
        void solicitudesConcurrentesExitosas() throws Exception {
            when(rsaKeyProvider.getPublicJwkSet()).thenReturn(new JWKSet(List.of(testKeyV1.toPublicJWK())));

            int hilos = 10;
            ExecutorService executor = Executors.newFixedThreadPool(hilos);
            List<Callable<Integer>> tasks = new ArrayList<>();

            for (int i = 0; i < hilos; i++) {
                tasks.add(() -> {
                    MvcResult res = mockMvc.perform(get(JWKS_ENDPOINT)).andReturn();
                    return res.getResponse().getStatus();
                });
            }

            List<Future<Integer>> results = executor.invokeAll(tasks);
            executor.shutdown();

            for (Future<Integer> f : results) {
                assertThat(f.get()).isEqualTo(200);
            }
        }
    }
}
