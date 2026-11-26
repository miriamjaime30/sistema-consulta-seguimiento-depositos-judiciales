package pe.gob.pj.ayacucho.identity.controller;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import pe.gob.pj.ayacucho.identity.config.SecurityConfig;
import pe.gob.pj.ayacucho.identity.dto.request.LoginRequest;
import pe.gob.pj.ayacucho.identity.dto.request.LogoutRequest;
import pe.gob.pj.ayacucho.identity.dto.request.RefreshTokenRequest;
import pe.gob.pj.ayacucho.identity.dto.response.LoginResponse;
import pe.gob.pj.ayacucho.identity.dto.response.TokenResponse;
import pe.gob.pj.ayacucho.identity.exception.AccountDisabledException;
import pe.gob.pj.ayacucho.identity.exception.AccountLockedException;
import pe.gob.pj.ayacucho.identity.exception.DistributedProtectionUnavailableException;
import pe.gob.pj.ayacucho.identity.exception.InvalidCredentialsException;
import pe.gob.pj.ayacucho.identity.exception.InvalidTokenException;
import pe.gob.pj.ayacucho.identity.exception.TokenCompromisedException;
import pe.gob.pj.ayacucho.identity.security.JwtAccessDeniedHandler;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationEntryPoint;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationFilter;
import pe.gob.pj.ayacucho.identity.security.RsaKeyProvider;
import pe.gob.pj.ayacucho.identity.security.TokenService;
import pe.gob.pj.ayacucho.identity.service.AuthenticationService;
import pe.gob.pj.ayacucho.identity.service.AuthenticationServiceImpl;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pruebas Web MVC y de cadena de filtros de seguridad para {@link AuthController}
 * y regresión de {@link JwksController} (TASK-ID-11 y TASK-ID-11-R1).
 */
@WebMvcTest(controllers = {AuthController.class, JwksController.class})
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        JwtAccessDeniedHandler.class
})
@DisplayName("Pruebas Web MVC: AuthController, SecurityConfig y Regresión JWKS (TASK-ID-11-R1)")
class AuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private AuthenticationService authenticationService;

    @MockBean
    private RsaKeyProvider rsaKeyProvider;

    @MockBean
    private TokenService tokenService;

    private static RSAKey samplePublicJwk;

    @BeforeAll
    static void initSampleKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        samplePublicJwk = new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                .privateKey((RSAPrivateKey) pair.getPrivate())
                .keyID("identity-2026-v1")
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .build()
                .toPublicJWK();
    }

    @Nested
    @DisplayName("1. Endpoint POST /api/v1/auth/login — Códigos HTTP y RFC 7807 (H-ID11-03)")
    class LoginEndpointTests {

        @Test
        @DisplayName("Login exitoso retorna HTTP 200 con tokens y resumen canónico del usuario")
        void loginExitosoRetorna200() throws Exception {
            UUID userId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
            LoginResponse mockResponse = new LoginResponse(
                    "TASK62K_REMOVED_TEST_FIXTURE.payload.sig",
                    "Bearer",
                    900L,
                    "a".repeat(64),
                    new LoginResponse.UserSummary(
                            userId,
                            "mvalenzuela",
                            "María",
                            "Valenzuela Alarcón",
                            "validador@example.test",
                            List.of("PERSONAL_VALIDADOR")
                    )
            );

            when(authenticationService.login(any(LoginRequest.class), any(), any())).thenReturn(mockResponse);

            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("User-Agent", "JUnit-MockMvc")
                            .content(objectMapper.writeValueAsString(
                                    Map.of("username", "validador@example.test", "password", "Password123!"))))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.accessToken", is("TASK62K_REMOVED_TEST_FIXTURE.payload.sig")))
                    .andExpect(jsonPath("$.tokenType", is("Bearer")))
                    .andExpect(jsonPath("$.expiresIn", is(900)))
                    .andExpect(jsonPath("$.refreshToken", is("a".repeat(64))))
                    .andExpect(jsonPath("$.user.id", is(userId.toString())))
                    .andExpect(jsonPath("$.user.username", is("mvalenzuela")))
                    .andExpect(jsonPath("$.user.correo", is("validador@example.test")))
                    .andExpect(jsonPath("$.user.roles[0]", is("PERSONAL_VALIDADOR")));
        }

        @Test
        @DisplayName("Credenciales incorrectas retornan HTTP 401 con ProblemDetail genérico")
        void credencialesIncorrectasRetornan401() throws Exception {
            when(authenticationService.login(any(LoginRequest.class), any(), any()))
                    .thenThrow(new InvalidCredentialsException(AuthenticationServiceImpl.INVALID_CREDENTIALS_MESSAGE));

            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    Map.of("username", "mvalenzuela", "password", "WrongPass!"))))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(401)))
                    .andExpect(jsonPath("$.title", is("Credenciales inválidas")))
                    .andExpect(jsonPath("$.detail", is("Nombre de usuario o contraseña incorrectos.")))
                    .andExpect(jsonPath("$.instance", is("/api/v1/auth/login")));
        }

        @Test
        @DisplayName("Cuenta bloqueada (5.º intento o bloqueo activo) retorna HTTP 423 Locked con ProblemDetail")
        void cuentaBloqueadaRetorna423() throws Exception {
            when(authenticationService.login(any(LoginRequest.class), any(), any()))
                    .thenThrow(new AccountLockedException(AuthenticationServiceImpl.ACCOUNT_LOCKED_MESSAGE));

            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    Map.of("username", "mvalenzuela", "password", "WrongPass5!"))))
                    .andExpect(status().isLocked())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(423)))
                    .andExpect(jsonPath("$.title", is("Cuenta bloqueada")))
                    .andExpect(jsonPath("$.instance", is("/api/v1/auth/login")));
        }

        @Test
        @DisplayName("Cuenta inactiva retorna HTTP 403 Forbidden con ProblemDetail")
        void cuentaInactivaRetorna403() throws Exception {
            when(authenticationService.login(any(LoginRequest.class), any(), any()))
                    .thenThrow(new AccountDisabledException(AuthenticationServiceImpl.ACCOUNT_DISABLED_MESSAGE));

            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    Map.of("username", "inactivo", "password", "Password123!"))))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(403)))
                    .andExpect(jsonPath("$.title", is("Cuenta inactiva")));
        }

        @Test
        @DisplayName("Redis indisponible retorna HTTP 503 Service Unavailable con ProblemDetail RFC 7807")
        void redisIndisponibleRetorna503() throws Exception {
            when(authenticationService.login(any(LoginRequest.class), any(), any()))
                    .thenThrow(new DistributedProtectionUnavailableException("Redis offline"));

            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    Map.of("username", "mvalenzuela", "password", "Password123!"))))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(503)))
                    .andExpect(jsonPath("$.title", is("Servicio no disponible")))
                    .andExpect(jsonPath("$.detail", is(
                            "El servicio de autenticación no se encuentra disponible temporalmente debido a indisponibilidad del servicio de protección distribuida.")));
        }

        @Test
        @DisplayName("H-ID11-03 (1): DTO inválido retorna HTTP 400 sin invocar servicio ni filtrar contraseñas rechazadas")
        void dtoInvalidoRetorna400SinFiltrarSecretos() throws Exception {
            String oversizedPassword = "SecretPrefix!" + "X".repeat(130);

            MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    Map.of("username", "mvalenzuela", "password", oversizedPassword))))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(400)))
                    .andReturn();

            assertThat(result.getResponse().getContentAsString()).doesNotContain("SecretPrefix!");
            verifyNoInteractions(authenticationService);

            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    Map.of("username", "u".repeat(151), "password", "Password123!"))))
                    .andExpect(status().isBadRequest());

            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    Map.of("username", "   ", "password", ""))))
                    .andExpect(status().isBadRequest());

            verifyNoInteractions(authenticationService);
        }

        @Test
        @DisplayName("H-ID11-03 (2): JSON mal formado dispara HttpMessageNotReadableException y retorna HTTP 400 genérico sin detalles Jackson")
        void jsonMalFormadoRetorna400SinExponerDetallesDeJacksonNiPayload() throws Exception {
            String malformedJson = "{ \"username\": \"mvalenzuela\", \"password\": \"SecretoMalFormado99!\" ";

            MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(malformedJson))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(400)))
                    .andExpect(jsonPath("$.title", is("Solicitud inválida")))
                    .andReturn();

            String body = result.getResponse().getContentAsString();
            assertThat(body)
                    .doesNotContain("SecretoMalFormado99!")
                    .doesNotContain("JsonParseException")
                    .doesNotContain("JsonEOFException")
                    .doesNotContain("com.fasterxml.jackson");
            verifyNoInteractions(authenticationService);
        }

        @Test
        @DisplayName("H-ID11-03 (3 y 4): IllegalArgumentException, IllegalStateException o DataAccessException internos NO se convierten en 400 ni filtran mensajes sensibles")
        void erroresInternosNoSeTransformanEn400NiFiltranDatosSensibles() throws Exception {
            Logger controllerLogger = (Logger) LoggerFactory.getLogger(AuthController.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            controllerLogger.addAppender(appender);

            try {
                // 1. IllegalArgumentException originada internamente -> HTTP 500 (NO 400)
                when(authenticationService.login(any(LoginRequest.class), any(), any()))
                        .thenThrow(new IllegalArgumentException("Bug interno idUsuario=null secret=ClaveInterna88!"));

                MvcResult iaeRes = mockMvc.perform(post("/api/v1/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(
                                        Map.of("username", "mvalenzuela", "password", "Password123!"))))
                        .andExpect(status().isInternalServerError())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(jsonPath("$.status", is(500)))
                        .andExpect(jsonPath("$.title", is("Error interno del servidor")))
                        .andExpect(jsonPath("$.detail", is("Ocurrió un error interno al procesar la solicitud.")))
                        .andReturn();

                assertThat(iaeRes.getResponse().getContentAsString())
                        .doesNotContain("ClaveInterna88!")
                        .doesNotContain("idUsuario");

                // 2. IllegalStateException interna (p. ej. H-ID11-06 correo nulo) -> HTTP 500 (NO 400 ni 401)
                when(authenticationService.login(any(LoginRequest.class), any(), any()))
                        .thenThrow(new IllegalStateException("Inconsistencia entidad correo=reservado@example.test"));

                MvcResult iseRes = mockMvc.perform(post("/api/v1/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(
                                        Map.of("username", "mvalenzuela", "password", "Password123!"))))
                        .andExpect(status().isInternalServerError())
                        .andExpect(jsonPath("$.status", is(500)))
                        .andReturn();

                assertThat(iseRes.getResponse().getContentAsString())
                        .doesNotContain("reservado@example.test")
                        .doesNotContain("Inconsistencia entidad");

                // 3. DataAccessException de infraestructura BD -> HTTP 500 (NO 400 ni 503 Redis)
                when(authenticationService.login(any(LoginRequest.class), any(), any()))
                        .thenThrow(new QueryTimeoutException("SELECT * FROM usuario WHERE correo='privado@example.test'"));

                MvcResult dbRes = mockMvc.perform(post("/api/v1/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(
                                        Map.of("username", "mvalenzuela", "password", "Password123!"))))
                        .andExpect(status().isInternalServerError())
                        .andExpect(jsonPath("$.status", is(500)))
                        .andReturn();

                assertThat(dbRes.getResponse().getContentAsString())
                        .doesNotContain("privado@example.test")
                        .doesNotContain("SELECT *");

                // Verifica también que los logs de error solo registran el nombre simple de clase sin datos sensibles
                assertThat(appender.list).hasSize(3);
                for (ILoggingEvent event : appender.list) {
                    assertThat(event.getFormattedMessage())
                            .doesNotContain("ClaveInterna88!")
                            .doesNotContain("reservado@example.test")
                            .doesNotContain("privado@example.test");
                    assertThat(event.getThrowableProxy()).isNull();
                }
            } finally {
                controllerLogger.detachAppender(appender);
                appender.stop();
            }
        }
    }

    @Nested
    @DisplayName("2. Endpoints POST /api/v1/auth/refresh y POST /api/v1/auth/logout (H-ID11-05)")
    class RefreshAndLogoutTests {

        @Test
        @DisplayName("POST /api/v1/auth/refresh exitoso retorna HTTP 200 con nuevo par de tokens")
        void refreshExitosoRetorna200() throws Exception {
            String oldToken = "1".repeat(64);
            String newToken = "2".repeat(64);
            when(authenticationService.refresh(any(RefreshTokenRequest.class), any(), any()))
                    .thenReturn(new TokenResponse("new.rs256.jwt", newToken));

            mockMvc.perform(post("/api/v1/auth/refresh")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("refreshToken", oldToken))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accessToken", is("new.rs256.jwt")))
                    .andExpect(jsonPath("$.refreshToken", is(newToken)))
                    .andExpect(jsonPath("$.tokenType", is("Bearer")))
                    .andExpect(jsonPath("$.expiresIn", is(900)));
        }

        @Test
        @DisplayName("POST /api/v1/auth/refresh con token inválido o comprometido retorna HTTP 401 sin exponer el token")
        void refreshConTokenInvalidoOComprometidoRetorna401() throws Exception {
            String leakedCandidate = "compromised_token_" + "9".repeat(46);
            when(authenticationService.refresh(any(RefreshTokenRequest.class), any(), any()))
                    .thenThrow(new TokenCompromisedException("Reúso detectado"));

            MvcResult compromisedRes = mockMvc.perform(post("/api/v1/auth/refresh")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("refreshToken", leakedCandidate))))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status", is(401)))
                    .andReturn();

            assertThat(compromisedRes.getResponse().getContentAsString()).doesNotContain(leakedCandidate);

            when(authenticationService.refresh(any(RefreshTokenRequest.class), any(), any()))
                    .thenThrow(new InvalidTokenException("Token expirado"));

            mockMvc.perform(post("/api/v1/auth/refresh")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("refreshToken", "3".repeat(64)))))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status", is(401)));
        }

        private JWTClaimsSet buildClaims(UUID userId, String username) {
            return new JWTClaimsSet.Builder()
                    .issuer("https://pj.ayacucho.gob.pe/identity")
                    .subject(userId.toString())
                    .jwtID(UUID.randomUUID().toString())
                    .issueTime(new Date())
                    .expirationTime(new Date(System.currentTimeMillis() + 900_000))
                    .claim("username", username)
                    .claim("correo", username + "@example.test")
                    .claim("roles", List.of("PERSONAL_JUDICIAL"))
                    .claim("authorities", List.of("DEPOSITO_REGISTRAR", "EXPEDIENTE_CONSULTAR"))
                    .build();
        }

        @Test
        @DisplayName("H-ID11-05 & TASK-RBAC-02 §2.5: POST /api/v1/auth/logout autenticado revoca su propia sesión y retorna HTTP 204")
        void logoutExitosoRetorna204SinCuerpo() throws Exception {
            UUID userId = UUID.randomUUID();
            String validJwt = "valid.jwt.token";
            String tokenToRevoke = "4".repeat(64);

            when(tokenService.validateAndParseAccessToken(validJwt))
                    .thenReturn(buildClaims(userId, "jperez"));
            doNothing().when(tokenService).revokeTokenForUser(eq(tokenToRevoke), eq(userId), any());

            mockMvc.perform(post("/api/v1/auth/logout")
                            .header("Authorization", "Bearer " + validJwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("refreshToken", tokenToRevoke))))
                    .andExpect(status().isNoContent())
                    .andExpect(content().string(""));

            verify(tokenService).validateAndParseAccessToken(validJwt);
            verify(tokenService).revokeTokenForUser(eq(tokenToRevoke), eq(userId), any());
            verifyNoInteractions(authenticationService);
        }

        @Test
        @DisplayName("TASK-RBAC-02 §2.5: POST /api/v1/auth/logout sin Access Token retorna HTTP 401 RFC 7807")
        void logoutSinAutenticacionRetorna401() throws Exception {
            mockMvc.perform(post("/api/v1/auth/logout")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("refreshToken", "5".repeat(64)))))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(401)))
                    .andExpect(jsonPath("$.title", is("No autenticado")));

            verify(tokenService, never()).revokeTokenForUser(any(), any(), any());
            verify(tokenService, never()).revokeToken(any());
            verifyNoInteractions(authenticationService);
        }

        @Test
        @DisplayName("TASK-RBAC-02 §2.5: POST /api/v1/auth/logout sobre refreshToken ajeno retorna HTTP 403 RFC 7807")
        void logoutTokenAjenoRetorna403() throws Exception {
            UUID actorId = UUID.randomUUID();
            String validJwt = "valid.actor.jwt";
            String foreignRefreshToken = "6".repeat(64);

            when(tokenService.validateAndParseAccessToken(validJwt))
                    .thenReturn(buildClaims(actorId, "jperez"));
            doThrow(new AccessDeniedException("Sesión perteneciente a otro usuario"))
                    .when(tokenService).revokeTokenForUser(eq(foreignRefreshToken), eq(actorId), any());

            mockMvc.perform(post("/api/v1/auth/logout")
                            .header("Authorization", "Bearer " + validJwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("refreshToken", foreignRefreshToken))))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/forbidden")))
                    .andExpect(jsonPath("$.title", is("Acceso denegado")))
                    .andExpect(jsonPath("$.status", is(403)));
        }

        @Test
        @DisplayName("Refresh y Logout con refreshToken en blanco o JSON mal formado retornan HTTP 400")
        void refreshYLogoutInvalidosRetornan400() throws Exception {
            UUID userId = UUID.randomUUID();
            String validJwt = "valid.badrequest.jwt";
            when(tokenService.validateAndParseAccessToken(validJwt))
                    .thenReturn(buildClaims(userId, "jperez"));

            mockMvc.perform(post("/api/v1/auth/refresh")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("refreshToken", " "))))
                    .andExpect(status().isBadRequest());

            mockMvc.perform(post("/api/v1/auth/logout")
                            .header("Authorization", "Bearer " + validJwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("refreshToken", ""))))
                    .andExpect(status().isBadRequest());

            mockMvc.perform(post("/api/v1/auth/logout")
                            .header("Authorization", "Bearer " + validJwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{ invalid_json "))
                    .andExpect(status().isBadRequest());

            verifyNoInteractions(authenticationService);
            verify(tokenService, never()).revokeTokenForUser(any(), any(), any());
        }
    }

    @Nested
    @DisplayName("3. Regresión de SecurityConfig y Endpoint JWKS")
    class SecurityConfigAndJwksRegressionTests {

        @Test
        @DisplayName("GET /.well-known/jwks.json permanece público y funcional (HTTP 200)")
        void jwksPermanecePublicoYFuncional() throws Exception {
            when(rsaKeyProvider.getPublicJwkSet()).thenReturn(new JWKSet(List.of(samplePublicJwk)));

            mockMvc.perform(get("/.well-known/jwks.json"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.keys[0].kid", is("identity-2026-v1")))
                    .andExpect(jsonPath("$.keys[0].alg", is("RS256")));
        }

        @Test
        @DisplayName("Métodos no autorizados y rutas protegidas siguen rechazando acceso anónimo con HTTP 401 (RFC 7807)")
        void rutasProtegidasYMetodosNoPermitidosSiguenBloqueados() throws Exception {
            mockMvc.perform(get("/api/v1/auth/login"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status", is(401)))
                    .andExpect(jsonPath("$.title", is("No autenticado")));

            mockMvc.perform(post("/.well-known/jwks.json"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status", is(401)))
                    .andExpect(jsonPath("$.title", is("No autenticado")));

            mockMvc.perform(get("/api/v1/users"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status", is(401)))
                    .andExpect(jsonPath("$.title", is("No autenticado")));
        }
    }

    @Nested
    @DisplayName("4. H-ID12-01: Exclusión selectiva en JwtAuthenticationFilter (shouldNotFilter)")
    class PublicEndpointsBypassJwtFilterTests {

        @Test
        @DisplayName("POST /api/v1/auth/refresh con access token expirado en Authorization no es bloqueado por el filtro y llega al controlador")
        void refreshWithExpiredBearerTokenBypassesFilterAndReachesController() throws Exception {
            String expiredToken = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.expiredTokenPayload.signature";
            RefreshTokenRequest request = new RefreshTokenRequest("valid-refresh-token-candidate-12345678901234567890123456789012");
            TokenResponse expectedResponse = new TokenResponse("new-access-token", "new-refresh-token", "Bearer", 900L);

            when(tokenService.validateAndParseAccessToken(expiredToken))
                    .thenThrow(new InvalidTokenException("El access token ha expirado"));
            when(authenticationService.refresh(any(RefreshTokenRequest.class), any(), any()))
                    .thenReturn(expectedResponse);

            mockMvc.perform(post("/api/v1/auth/refresh")
                            .header("Authorization", "Bearer " + expiredToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accessToken", is("new-access-token")))
                    .andExpect(jsonPath("$.refreshToken", is("new-refresh-token")))
                    .andExpect(jsonPath("$.tokenType", is("Bearer")));

            verify(authenticationService).refresh(any(RefreshTokenRequest.class), any(), any());
            verifyNoInteractions(tokenService);
        }

        @Test
        @DisplayName("POST /api/v1/auth/logout con access token expirado en Authorization es rechazado con HTTP 401 (TASK-RBAC-02 §2.5)")
        void logoutWithExpiredBearerTokenIsRejectedWith401() throws Exception {
            String expiredToken = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.expiredTokenPayload.signature";
            LogoutRequest request = new LogoutRequest("valid-refresh-token-candidate-12345678901234567890123456789012");

            when(tokenService.validateAndParseAccessToken(expiredToken))
                    .thenThrow(new InvalidTokenException("El access token ha expirado"));

            mockMvc.perform(post("/api/v1/auth/logout")
                            .header("Authorization", "Bearer " + expiredToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(401)))
                    .andExpect(jsonPath("$.title", is("No autenticado")));

            verify(tokenService).validateAndParseAccessToken(expiredToken);
            verify(tokenService, never()).revokeTokenForUser(any(), any(), any());
            verifyNoInteractions(authenticationService);
        }

        @Test
        @DisplayName("POST /api/v1/auth/login con access token expirado accidentalmente en Authorization no es bloqueado por el filtro y procesa el login")
        void loginWithExpiredBearerTokenBypassesFilterAndProcessesLogin() throws Exception {
            String expiredToken = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.expiredTokenPayload.signature";
            LoginRequest request = new LoginRequest("admin_user", "ClaveSecreta123!");
            UUID userId = UUID.randomUUID();
            LoginResponse expectedResponse = new LoginResponse(
                    "new-access-token",
                    "Bearer",
                    900L,
                    "b".repeat(64),
                    new LoginResponse.UserSummary(
                            userId,
                            "admin_user",
                            "Admin",
                            "Perez",
                            "admin@example.test",
                            List.of("ADMINISTRADOR")
                    )
            );

            when(tokenService.validateAndParseAccessToken(expiredToken))
                    .thenThrow(new InvalidTokenException("El access token ha expirado"));
            when(authenticationService.login(any(LoginRequest.class), any(), any()))
                    .thenReturn(expectedResponse);

            mockMvc.perform(post("/api/v1/auth/login")
                            .header("Authorization", "Bearer " + expiredToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accessToken", is("new-access-token")))
                    .andExpect(jsonPath("$.user.username", is("admin_user")));

            verify(authenticationService).login(any(LoginRequest.class), any(), any());
            verifyNoInteractions(tokenService);
        }

        @Test
        @DisplayName("GET /.well-known/jwks.json con access token expirado en Authorization no es bloqueado por el filtro")
        void getJwksWithExpiredBearerTokenBypassesFilterAndReturns200() throws Exception {
            String expiredToken = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.expiredTokenPayload.signature";

            when(tokenService.validateAndParseAccessToken(expiredToken))
                    .thenThrow(new InvalidTokenException("El access token ha expirado"));
            when(rsaKeyProvider.getPublicJwkSet()).thenReturn(new JWKSet(List.of(samplePublicJwk)));

            mockMvc.perform(get("/.well-known/jwks.json")
                            .header("Authorization", "Bearer " + expiredToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.keys[0].kid", is("identity-2026-v1")));

            verifyNoInteractions(tokenService);
        }

        @Test
        @DisplayName("Ruta privada con Bearer token expirado NO se excluye y responde HTTP 401")
        void privateRouteWithExpiredBearerTokenIsRejectedWith401() throws Exception {
            String expiredToken = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.expiredTokenPayload.signature";

            when(tokenService.validateAndParseAccessToken(expiredToken))
                    .thenThrow(new InvalidTokenException("El access token ha expirado"));

            mockMvc.perform(get("/api/v1/users")
                            .header("Authorization", "Bearer " + expiredToken))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status", is(401)))
                    .andExpect(jsonPath("$.title", is("No autenticado")));

            verify(tokenService).validateAndParseAccessToken(expiredToken);
        }
    }
}
