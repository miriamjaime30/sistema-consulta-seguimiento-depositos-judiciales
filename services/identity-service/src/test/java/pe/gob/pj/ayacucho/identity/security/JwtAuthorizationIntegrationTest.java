package pe.gob.pj.ayacucho.identity.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.gob.pj.ayacucho.identity.config.SecurityConfig;
import pe.gob.pj.ayacucho.identity.exception.InvalidTokenException;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pruebas de integración Web MVC y cadena de seguridad para la validación de JWT,
 * manejo de errores RFC 7807 (401/403) y autorización basada en roles y permisos
 * (TASK-ID-12, RF-05, CA-05.4, RNF-SEC-02, {@code design.md} §5).
 */
@WebMvcTest(controllers = {JwtAuthorizationIntegrationTest.TestProtectedController.class})
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        JwtAccessDeniedHandler.class
})
@DisplayName("Pruebas de Integración Web MVC: Filtro JWT, Roles y Permisos (TASK-ID-12)")
class JwtAuthorizationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private TokenService tokenService;

    private static final String ISSUER = "https://pj.ayacucho.gob.pe/identity";
    private static final String KID = "identity-2026-v1";
    private static final UUID USER_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String USERNAME = "admin_user";
    private static final String CORREO = "admin@example.test";

    private static RSAPrivateKey testPrivateKey;
    private static RSAPublicKey testPublicKey;

    @BeforeAll
    static void generateTestKeys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        testPrivateKey = (RSAPrivateKey) pair.getPrivate();
        testPublicKey = (RSAPublicKey) pair.getPublic();
    }

    private String createSignedJwt(List<String> roles, List<String> authorities) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(USER_ID.toString())
                .jwtID(UUID.randomUUID().toString())
                .issueTime(new Date())
                .expirationTime(new Date(System.currentTimeMillis() + 900_000))
                .claim("username", USERNAME)
                .claim("correo", CORREO)
                .claim("roles", roles)
                .claim("authorities", authorities)
                .build();

        SignedJWT signedJWT = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KID).build(),
                claims
        );
        signedJWT.sign(new RSASSASigner(testPrivateKey));
        return signedJWT.serialize();
    }

    @Nested
    @DisplayName("1. Autenticación — Respuestas HTTP 401 bajo RFC 7807")
    class AuthenticationTests {

        @Test
        @DisplayName("Petición a endpoint protegido sin token retorna HTTP 401 y ProblemDetail con type, title, status")
        void unauthenticatedAccessReturns401ProblemDetail() throws Exception {
            mockMvc.perform(get("/api/v1/test/protected"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/unauthorized")))
                    .andExpect(jsonPath("$.title", is("No autenticado")))
                    .andExpect(jsonPath("$.status", is(401)))
                    .andExpect(jsonPath("$.detail", is("Acceso denegado: se requiere un token de acceso válido para acceder a este recurso.")))
                    .andExpect(jsonPath("$.instance", is("/api/v1/test/protected")));
        }

        @Test
        @DisplayName("Petición con token expirado retorna HTTP 401 y ProblemDetail")
        void expiredTokenReturns401ProblemDetail() throws Exception {
            String token = "expired.jwt.token";
            when(tokenService.validateAndParseAccessToken(token))
                    .thenThrow(new InvalidTokenException("El access token ha expirado"));

            mockMvc.perform(get("/api/v1/test/protected")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/unauthorized")))
                    .andExpect(jsonPath("$.title", is("No autenticado")))
                    .andExpect(jsonPath("$.status", is(401)));
        }

        @Test
        @DisplayName("Petición con firma alterada retorna HTTP 401 y ProblemDetail")
        void corruptedSignatureReturns401ProblemDetail() throws Exception {
            String token = "corrupted.signature.token";
            when(tokenService.validateAndParseAccessToken(token))
                    .thenThrow(new InvalidTokenException("Firma criptográfica del token inválida"));

            mockMvc.perform(get("/api/v1/test/protected")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(401)));
        }

        @Test
        @DisplayName("Petición con Bearer vacío retorna HTTP 401 y ProblemDetail")
        void emptyBearerTokenReturns401ProblemDetail() throws Exception {
            mockMvc.perform(get("/api/v1/test/protected")
                            .header("Authorization", "Bearer "))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(401)));
        }
    }

    @Nested
    @DisplayName("2. Autorización por Roles — Expresiones @PreAuthorize('hasRole(...)')")
    class RoleBasedAuthorizationTests {

        @Test
        @DisplayName("Usuario con rol ADMINISTRADOR accede exitosamente a recurso restringido a administradores")
        void adminUserAccessesAdminEndpointSuccessfully() throws Exception {
            String token = createSignedJwt(List.of("ADMINISTRADOR"), List.of());
            SignedJWT signedJWT = SignedJWT.parse(token);
            when(tokenService.validateAndParseAccessToken(token)).thenReturn(signedJWT.getJWTClaimsSet());

            mockMvc.perform(get("/api/v1/test/admin-only")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message", is("Bienvenido administrador: admin_user")));
        }

        @Test
        @DisplayName("Usuario con rol PERSONAL_JUDICIAL es rechazado con HTTP 403 al acceder a recurso de ADMINISTRADOR")
        void judicialUserRejectedFromAdminEndpointWith403() throws Exception {
            String token = createSignedJwt(List.of("PERSONAL_JUDICIAL"), List.of("DEPOSITO_REGISTRAR"));
            SignedJWT signedJWT = SignedJWT.parse(token);
            when(tokenService.validateAndParseAccessToken(token)).thenReturn(signedJWT.getJWTClaimsSet());

            mockMvc.perform(get("/api/v1/test/admin-only")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/forbidden")))
                    .andExpect(jsonPath("$.title", is("Acceso denegado")))
                    .andExpect(jsonPath("$.status", is(403)))
                    .andExpect(jsonPath("$.detail", is("No cuenta con los privilegios requeridos para acceder a este recurso.")))
                    .andExpect(jsonPath("$.instance", is("/api/v1/test/admin-only")));
        }
    }

    @Nested
    @DisplayName("3. Autorización por Permisos Granulares — @PreAuthorize('hasAuthority(...)')")
    class PermissionBasedAuthorizationTests {

        @Test
        @DisplayName("Usuario con permiso USUARIO_CREAR accede exitosamente a endpoint correspondiente")
        void userWithPermissionAccessesEndpointSuccessfully() throws Exception {
            String token = createSignedJwt(List.of("PERSONAL_VALIDADOR"), List.of("USUARIO_CREAR"));
            SignedJWT signedJWT = SignedJWT.parse(token);
            when(tokenService.validateAndParseAccessToken(token)).thenReturn(signedJWT.getJWTClaimsSet());

            mockMvc.perform(post("/api/v1/test/usuario-crear")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.operacion", is("USUARIO_CREAR ejecutada exitosamente")));
        }

        @Test
        @DisplayName("Usuario sin permiso USUARIO_CREAR es rechazado con HTTP 403 ProblemDetail")
        void userWithoutPermissionRejectedWith403() throws Exception {
            String token = createSignedJwt(List.of("PERSONAL_VALIDADOR"), List.of("DEPOSITO_VALIDAR"));
            SignedJWT signedJWT = SignedJWT.parse(token);
            when(tokenService.validateAndParseAccessToken(token)).thenReturn(signedJWT.getJWTClaimsSet());

            mockMvc.perform(post("/api/v1/test/usuario-crear")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/forbidden")))
                    .andExpect(jsonPath("$.title", is("Acceso denegado")))
                    .andExpect(jsonPath("$.status", is(403)))
                    .andExpect(jsonPath("$.detail", is("No cuenta con los privilegios requeridos para acceder a este recurso.")))
                    .andExpect(jsonPath("$.instance", is("/api/v1/test/usuario-crear")));
        }

        @Test
        @DisplayName("Roles judiciales con EXPEDIENTE_CONSULTAR acceden y ADMINISTRADOR sin ese permiso recibe HTTP 403")
        void expedienteConsultarAuthorityAllowsJudicialRolesAndBlocksAdmin() throws Exception {
            for (String role : List.of("PERSONAL_JUDICIAL", "PERSONAL_VALIDADOR")) {
                String token = createSignedJwt(List.of(role), List.of("EXPEDIENTE_CONSULTAR"));
                SignedJWT signedJWT = SignedJWT.parse(token);
                when(tokenService.validateAndParseAccessToken(token)).thenReturn(signedJWT.getJWTClaimsSet());

                mockMvc.perform(get("/api/v1/test/expediente-consultar")
                                .header("Authorization", "Bearer " + token))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.operacion", is("EXPEDIENTE_CONSULTAR ejecutada exitosamente")));
            }

            String adminToken = createSignedJwt(
                    List.of("ADMINISTRADOR"), List.of("USUARIO_CREAR", "USUARIO_MODIFICAR"));
            SignedJWT adminSignedJwt = SignedJWT.parse(adminToken);
            when(tokenService.validateAndParseAccessToken(adminToken)).thenReturn(adminSignedJwt.getJWTClaimsSet());

            mockMvc.perform(get("/api/v1/test/expediente-consultar")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status", is(403)));
        }

        @Test
        @DisplayName("Authorities ASOCIACION_* separan solicitud vs validación y bloquean a ADMINISTRADOR")
        void associationRevocationAuthoritiesSeparateRolesAndBlockAdmin() throws Exception {
            String judicialToken = createSignedJwt(
                    List.of("PERSONAL_JUDICIAL"),
                    List.of("ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_SOLICITAR"));
            when(tokenService.validateAndParseAccessToken(judicialToken))
                    .thenReturn(SignedJWT.parse(judicialToken).getJWTClaimsSet());

            String validadorToken = createSignedJwt(
                    List.of("PERSONAL_VALIDADOR"),
                    List.of("ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_VALIDAR", "DEPOSITO_VALIDAR"));
            when(tokenService.validateAndParseAccessToken(validadorToken))
                    .thenReturn(SignedJWT.parse(validadorToken).getJWTClaimsSet());

            String adminToken = createSignedJwt(
                    List.of("ADMINISTRADOR"),
                    List.of("USUARIO_CREAR", "USUARIO_MODIFICAR"));
            when(tokenService.validateAndParseAccessToken(adminToken))
                    .thenReturn(SignedJWT.parse(adminToken).getJWTClaimsSet());

            mockMvc.perform(post("/api/v1/test/asociacion-revocar-solicitar")
                            .header("Authorization", "Bearer " + judicialToken))
                    .andExpect(status().isOk());
            mockMvc.perform(post("/api/v1/test/asociacion-revocar-validar")
                            .header("Authorization", "Bearer " + judicialToken))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/test/asociacion-revocar-validar")
                            .header("Authorization", "Bearer " + validadorToken))
                    .andExpect(status().isOk());
            mockMvc.perform(post("/api/v1/test/asociacion-revocar-solicitar")
                            .header("Authorization", "Bearer " + validadorToken))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/test/asociacion-revocar-solicitar")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/test/asociacion-revocar-validar")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("4. Inyección de @AuthenticationPrincipal UserPrincipal")
    class AuthenticationPrincipalTests {

        @Test
        @DisplayName("@AuthenticationPrincipal inyecta correctamente el UserPrincipal con todos sus campos")
        void authenticationPrincipalResolvesCorrectly() throws Exception {
            String token = createSignedJwt(List.of("ADMINISTRADOR"), List.of("USUARIO_CREAR", "USUARIO_MODIFICAR"));
            SignedJWT signedJWT = SignedJWT.parse(token);
            when(tokenService.validateAndParseAccessToken(token)).thenReturn(signedJWT.getJWTClaimsSet());

            mockMvc.perform(get("/api/v1/test/me")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.idUsuario", is(USER_ID.toString())))
                    .andExpect(jsonPath("$.username", is(USERNAME)))
                    .andExpect(jsonPath("$.correo", is(CORREO)))
                    .andExpect(jsonPath("$.roles[0]", is("ADMINISTRADOR")))
                    .andExpect(jsonPath("$.authorities.length()", is(2)));
        }

        @Test
        @DisplayName("Rol BENEFICIARIO recibe sus permisos propios mínimos y queda aislado de permisos internos")
        void beneficiaryRoleClaimsAreIsolatedFromInternalAuthorities() throws Exception {
            String token = createSignedJwt(
                    List.of("BENEFICIARIO"),
                    List.of(
                            "BENEFICIARIO_EXPEDIENTE_CONSULTAR",
                            "BENEFICIARIO_DEPOSITO_CONSULTAR",
                            "REPORTE_PROPIO_CONSULTAR",
                            "CONSTANCIA_SOLICITAR"
                    ));
            SignedJWT signedJWT = SignedJWT.parse(token);
            when(tokenService.validateAndParseAccessToken(token)).thenReturn(signedJWT.getJWTClaimsSet());

            mockMvc.perform(get("/api/v1/test/beneficiario-deposito")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/api/v1/test/expediente-consultar")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/test/usuario-crear")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
    }

    /**
     * Controlador auxiliar de pruebas para verificar reglas de seguridad y anotaciones @PreAuthorize.
     */
    @RestController
    @RequestMapping("/api/v1/test")
    static class TestProtectedController {

        @GetMapping("/protected")
        public ResponseEntity<Map<String, String>> protectedEndpoint() {
            return ResponseEntity.ok(Map.of("status", "acceso_concedido"));
        }

        @GetMapping("/admin-only")
        @PreAuthorize("hasRole('ADMINISTRADOR')")
        public ResponseEntity<Map<String, String>> adminEndpoint(@AuthenticationPrincipal UserPrincipal principal) {
            return ResponseEntity.ok(Map.of(
                    "status", "ok",
                    "message", "Bienvenido administrador: " + principal.getName()
            ));
        }

        @PostMapping("/usuario-crear")
        @PreAuthorize("hasAuthority('USUARIO_CREAR')")
        public ResponseEntity<Map<String, String>> usuarioCrearEndpoint() {
            return ResponseEntity.ok(Map.of("operacion", "USUARIO_CREAR ejecutada exitosamente"));
        }

        @GetMapping("/expediente-consultar")
        @PreAuthorize("hasAuthority('EXPEDIENTE_CONSULTAR')")
        public ResponseEntity<Map<String, String>> expedienteConsultarEndpoint() {
            return ResponseEntity.ok(Map.of("operacion", "EXPEDIENTE_CONSULTAR ejecutada exitosamente"));
        }

        @GetMapping("/beneficiario-deposito")
        @PreAuthorize("hasAuthority('BENEFICIARIO_DEPOSITO_CONSULTAR')")
        public ResponseEntity<Map<String, String>> beneficiarioDepositoEndpoint() {
            return ResponseEntity.ok(Map.of("operacion", "BENEFICIARIO_DEPOSITO_CONSULTAR ejecutada exitosamente"));
        }

        @PostMapping("/asociacion-revocar-solicitar")
        @PreAuthorize("hasAuthority('ASOCIACION_REVOCAR_SOLICITAR')")
        public ResponseEntity<Map<String, String>> asociacionRevocarSolicitarEndpoint() {
            return ResponseEntity.ok(Map.of("operacion", "ASOCIACION_REVOCAR_SOLICITAR ejecutada exitosamente"));
        }

        @PostMapping("/asociacion-revocar-validar")
        @PreAuthorize("hasAuthority('ASOCIACION_REVOCAR_VALIDAR')")
        public ResponseEntity<Map<String, String>> asociacionRevocarValidarEndpoint() {
            return ResponseEntity.ok(Map.of("operacion", "ASOCIACION_REVOCAR_VALIDAR ejecutada exitosamente"));
        }

        @GetMapping("/me")
        public ResponseEntity<UserPrincipal> meEndpoint(@AuthenticationPrincipal UserPrincipal principal) {
            return ResponseEntity.ok(principal);
        }
    }
}
