package pe.gob.pj.ayacucho.identity.security;

import com.nimbusds.jwt.JWTClaimsSet;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import pe.gob.pj.ayacucho.identity.exception.InvalidTokenException;

import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pruebas unitarias para {@link JwtAuthenticationFilter} (TASK-ID-12, RF-05, RNF-SEC-02).
 *
 * <p>Verifica:
 * <ul>
 *   <li>Extracción y parseo local de Bearer tokens.</li>
 *   <li>Mapeo correcto de roles con prefijo ROLE_ y permisos granulares.</li>
 *   <li>Establecimiento seguro del contexto de autenticación en {@link SecurityContextHolder}.</li>
 *   <li>Rechazo de tokens expirados, firmas inválidas, kid desconocido, emisor erróneo y algoritmos no permitidos.</li>
 *   <li>Paso transparente cuando no existe encabezado Bearer (para rutas públicas o rechazo perimetral).</li>
 *   <li>Aislamiento estricto: cero dependencias con PostgreSQL, Redis o servicios remotos.</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Pruebas Unitarias: JwtAuthenticationFilter (TASK-ID-12)")
class JwtAuthenticationFilterTest {

    @Mock
    private TokenService tokenService;

    @Mock
    private JwtAuthenticationEntryPoint authenticationEntryPoint;

    @Mock
    private HttpServletRequest request;

    @Mock
    private HttpServletResponse response;

    @Mock
    private FilterChain filterChain;

    private JwtAuthenticationFilter filter;

    private static final String VALID_TOKEN = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCIsImtpZCI6ImlkZW50aXR5LTIwMjYtdjEifQ.sample.sig";
    private static final UUID USER_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
    private static final String USERNAME = "mvalenzuela";
    private static final String CORREO = "validador@example.test";
    private static final String ISSUER = "https://pj.ayacucho.gob.pe/identity";

    @BeforeEach
    void setUp() {
        filter = new JwtAuthenticationFilter(tokenService, authenticationEntryPoint);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private JWTClaimsSet createStandardClaims(List<String> roles, List<String> authorities) {
        return new JWTClaimsSet.Builder()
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
    }

    @Nested
    @DisplayName("1. Peticiones válidas y autenticación exitosa")
    class ValidAuthenticationTests {

        @Test
        @DisplayName("Token JWT válido establece SecurityContext con UserPrincipal y GrantedAuthorities correctas")
        void validJwtEstablishesSecurityContext() throws Exception {
            when(request.getHeader("Authorization")).thenReturn("Bearer " + VALID_TOKEN);

            JWTClaimsSet claims = createStandardClaims(
                    List.of("PERSONAL_VALIDADOR", "ADMINISTRADOR"),
                    List.of("DEPOSITO_VALIDAR", "USUARIO_CREAR")
            );
            when(tokenService.validateAndParseAccessToken(VALID_TOKEN)).thenReturn(claims);

            filter.doFilterInternal(request, response, filterChain);

            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            assertThat(auth).isNotNull();
            assertThat(auth.isAuthenticated()).isTrue();
            assertThat(auth.getPrincipal()).isInstanceOf(UserPrincipal.class);

            UserPrincipal principal = (UserPrincipal) auth.getPrincipal();
            assertThat(principal.idUsuario()).isEqualTo(USER_ID);
            assertThat(principal.username()).isEqualTo(USERNAME);
            assertThat(principal.correo()).isEqualTo(CORREO);
            assertThat(principal.roles()).containsExactlyInAnyOrder("PERSONAL_VALIDADOR", "ADMINISTRADOR");
            assertThat(principal.authorities()).containsExactlyInAnyOrder("DEPOSITO_VALIDAR", "USUARIO_CREAR");
            assertThat(principal.getName()).isEqualTo(USERNAME);

            List<String> authorityStrings = auth.getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority)
                    .toList();

            // Los roles deben tener prefijo ROLE_ y los permisos deben conservar su código exacto
            assertThat(authorityStrings).containsExactlyInAnyOrder(
                    "ROLE_PERSONAL_VALIDADOR",
                    "ROLE_ADMINISTRADOR",
                    "DEPOSITO_VALIDAR",
                    "USUARIO_CREAR"
            );

            verify(filterChain).doFilter(request, response);
            verifyNoInteractions(authenticationEntryPoint);
        }

        @Test
        @DisplayName("Roles que ya incluyen prefijo ROLE_ no se duplican")
        void rolesWithPrefixAreNotDuplicated() throws Exception {
            when(request.getHeader("Authorization")).thenReturn("Bearer " + VALID_TOKEN);

            JWTClaimsSet claims = createStandardClaims(
                    List.of("ROLE_ADMINISTRADOR", "PERSONAL_JUDICIAL"),
                    List.of("REPORTE_CONSULTAR")
            );
            when(tokenService.validateAndParseAccessToken(VALID_TOKEN)).thenReturn(claims);

            filter.doFilterInternal(request, response, filterChain);

            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            assertThat(auth).isNotNull();

            List<String> authorityStrings = auth.getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority)
                    .toList();

            assertThat(authorityStrings).containsExactlyInAnyOrder(
                    "ROLE_ADMINISTRADOR",
                    "ROLE_PERSONAL_JUDICIAL",
                    "REPORTE_CONSULTAR"
            );
        }

        @Test
        @DisplayName("Prefijo 'bearer ' en minúsculas es aceptado (case-insensitive)")
        void lowercaseBearerPrefixAccepted() throws Exception {
            when(request.getHeader("Authorization")).thenReturn("bearer " + VALID_TOKEN);

            JWTClaimsSet claims = createStandardClaims(List.of("ADMINISTRADOR"), List.of("USUARIO_CREAR"));
            when(tokenService.validateAndParseAccessToken(VALID_TOKEN)).thenReturn(claims);

            filter.doFilterInternal(request, response, filterChain);

            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            assertThat(auth).isNotNull();
            assertThat(auth.getName()).isEqualTo(USERNAME);
            verify(filterChain).doFilter(request, response);
        }
    }

    @Nested
    @DisplayName("2. Peticiones sin encabezado Bearer o con encabezados no-Bearer")
    class NonBearerRequestTests {

        @Test
        @DisplayName("Encabezado Authorization nulo continúa la cadena sin establecer autenticación")
        void nullAuthorizationHeaderPassesThrough() throws Exception {
            when(request.getHeader("Authorization")).thenReturn(null);

            filter.doFilterInternal(request, response, filterChain);

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(filterChain).doFilter(request, response);
            verifyNoInteractions(tokenService);
            verifyNoInteractions(authenticationEntryPoint);
        }

        @Test
        @DisplayName("Encabezado Authorization no-Bearer (ej. Basic) continúa la cadena sin autenticar")
        void nonBearerHeaderPassesThrough() throws Exception {
            when(request.getHeader("Authorization")).thenReturn("Basic dXNlcjpwYXNzd29yZA==");

            filter.doFilterInternal(request, response, filterChain);

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(filterChain).doFilter(request, response);
            verifyNoInteractions(tokenService);
            verifyNoInteractions(authenticationEntryPoint);
        }

        @Test
        @DisplayName("Encabezado Bearer con token en blanco rechaza con HTTP 401 mediante entry point")
        void blankBearerTokenRejectsWith401() throws Exception {
            when(request.getHeader("Authorization")).thenReturn("Bearer    ");

            filter.doFilterInternal(request, response, filterChain);

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(authenticationEntryPoint).commence(eq(request), eq(response), any(BadCredentialsException.class));
            verify(filterChain, never()).doFilter(request, response);
            verifyNoInteractions(tokenService);
        }
    }

    @Nested
    @DisplayName("3. Rechazo de tokens inválidos, expirados o manipulados")
    class InvalidTokenTests {

        @Test
        @DisplayName("Token expirado: limpia SecurityContext y delega en authenticationEntryPoint")
        void expiredTokenRejectsWith401() throws Exception {
            when(request.getHeader("Authorization")).thenReturn("Bearer " + VALID_TOKEN);
            when(tokenService.validateAndParseAccessToken(VALID_TOKEN))
                    .thenThrow(new InvalidTokenException("El access token ha expirado"));

            filter.doFilterInternal(request, response, filterChain);

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(authenticationEntryPoint).commence(eq(request), eq(response), any(BadCredentialsException.class));
            verify(filterChain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("Firma criptográfica inválida: rechaza y limpia contexto")
        void invalidSignatureRejectsWith401() throws Exception {
            when(request.getHeader("Authorization")).thenReturn("Bearer " + VALID_TOKEN);
            when(tokenService.validateAndParseAccessToken(VALID_TOKEN))
                    .thenThrow(new InvalidTokenException("Firma criptográfica del token inválida"));

            filter.doFilterInternal(request, response, filterChain);

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(authenticationEntryPoint).commence(eq(request), eq(response), any(BadCredentialsException.class));
            verify(filterChain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("Identificador kid desconocido: rechaza y limpia contexto")
        void unknownKidRejectsWith401() throws Exception {
            when(request.getHeader("Authorization")).thenReturn("Bearer " + VALID_TOKEN);
            when(tokenService.validateAndParseAccessToken(VALID_TOKEN))
                    .thenThrow(new InvalidTokenException("No se encontró clave pública vigente para el identificador 'kid'"));

            filter.doFilterInternal(request, response, filterChain);

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(authenticationEntryPoint).commence(eq(request), eq(response), any(BadCredentialsException.class));
            verify(filterChain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("Emisor institucional inválido: rechaza y limpia contexto")
        void invalidIssuerRejectsWith401() throws Exception {
            when(request.getHeader("Authorization")).thenReturn("Bearer " + VALID_TOKEN);
            when(tokenService.validateAndParseAccessToken(VALID_TOKEN))
                    .thenThrow(new InvalidTokenException("Emisor inválido en el token: https://malicious.issuer.test"));

            filter.doFilterInternal(request, response, filterChain);

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(authenticationEntryPoint).commence(eq(request), eq(response), any(BadCredentialsException.class));
            verify(filterChain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("Algoritmo no permitido (ej. HS256): rechaza y limpia contexto")
        void nonRs256AlgorithmRejectsWith401() throws Exception {
            when(request.getHeader("Authorization")).thenReturn("Bearer " + VALID_TOKEN);
            when(tokenService.validateAndParseAccessToken(VALID_TOKEN))
                    .thenThrow(new InvalidTokenException("Algoritmo criptográfico no permitido: HS256"));

            filter.doFilterInternal(request, response, filterChain);

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(authenticationEntryPoint).commence(eq(request), eq(response), any(BadCredentialsException.class));
            verify(filterChain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("Formato de token malformado: rechaza y limpia contexto")
        void malformedTokenRejectsWith401() throws Exception {
            String malformedToken = "not.a.valid.jwt";
            when(request.getHeader("Authorization")).thenReturn("Bearer " + malformedToken);
            when(tokenService.validateAndParseAccessToken(malformedToken))
                    .thenThrow(new InvalidTokenException("Formato de token JWT mal formado"));

            filter.doFilterInternal(request, response, filterChain);

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(authenticationEntryPoint).commence(eq(request), eq(response), any(BadCredentialsException.class));
            verify(filterChain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("Claim sub que no es UUID válido: rechaza y limpia contexto")
        void nonUuidSubjectRejectsWith401() throws Exception {
            when(request.getHeader("Authorization")).thenReturn("Bearer " + VALID_TOKEN);

            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(ISSUER)
                    .subject("not-a-valid-uuid")
                    .jwtID(UUID.randomUUID().toString())
                    .claim("username", USERNAME)
                    .claim("correo", CORREO)
                    .claim("roles", List.of("ADMINISTRADOR"))
                    .claim("authorities", List.of("USUARIO_CREAR"))
                    .build();

            when(tokenService.validateAndParseAccessToken(VALID_TOKEN)).thenReturn(claims);

            filter.doFilterInternal(request, response, filterChain);

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(authenticationEntryPoint).commence(eq(request), eq(response), any(BadCredentialsException.class));
            verify(filterChain, never()).doFilter(request, response);
        }
    }

    @Nested
    @DisplayName("4. Exclusión selectiva de rutas públicas (shouldNotFilter — H-ID12-01)")
    class ShouldNotFilterTests {

        @Test
        @DisplayName("Omite GET /.well-known/jwks.json")
        void shouldNotFilter_getJwks_returnsTrue() {
            when(request.getMethod()).thenReturn("GET");
            when(request.getServletPath()).thenReturn("/.well-known/jwks.json");

            assertThat(filter.shouldNotFilter(request)).isTrue();
        }

        @Test
        @DisplayName("Omite POST /api/v1/auth/login")
        void shouldNotFilter_postLogin_returnsTrue() {
            when(request.getMethod()).thenReturn("POST");
            when(request.getServletPath()).thenReturn("/api/v1/auth/login");

            assertThat(filter.shouldNotFilter(request)).isTrue();
        }

        @Test
        @DisplayName("Omite POST /api/v1/auth/refresh")
        void shouldNotFilter_postRefresh_returnsTrue() {
            when(request.getMethod()).thenReturn("POST");
            when(request.getServletPath()).thenReturn("/api/v1/auth/refresh");

            assertThat(filter.shouldNotFilter(request)).isTrue();
        }

        @Test
        @DisplayName("No omite POST /api/v1/auth/logout (requiere Access Token JWT válido - TASK-RBAC-02 §2.5)")
        void shouldNotFilter_postLogout_returnsFalse() {
            when(request.getMethod()).thenReturn("POST");
            when(request.getServletPath()).thenReturn("/api/v1/auth/logout");

            assertThat(filter.shouldNotFilter(request)).isFalse();
        }

        @Test
        @DisplayName("No omite GET /api/v1/auth/refresh (método no autorizado)")
        void shouldNotFilter_getRefresh_returnsFalse() {
            when(request.getMethod()).thenReturn("GET");
            when(request.getServletPath()).thenReturn("/api/v1/auth/refresh");

            assertThat(filter.shouldNotFilter(request)).isFalse();
        }

        @Test
        @DisplayName("No omite POST /.well-known/jwks.json (método no autorizado)")
        void shouldNotFilter_postJwks_returnsFalse() {
            when(request.getMethod()).thenReturn("POST");
            when(request.getServletPath()).thenReturn("/.well-known/jwks.json");

            assertThat(filter.shouldNotFilter(request)).isFalse();
        }

        @Test
        @DisplayName("No omite GET /api/v1/auth/login (método no autorizado)")
        void shouldNotFilter_getLogin_returnsFalse() {
            when(request.getMethod()).thenReturn("GET");
            when(request.getServletPath()).thenReturn("/api/v1/auth/login");

            assertThat(filter.shouldNotFilter(request)).isFalse();
        }

        @Test
        @DisplayName("No omite ruta privada no autorizada bajo /api/v1/auth/ (ej. POST /api/v1/auth/test-private)")
        void shouldNotFilter_unauthorizedAuthRoute_returnsFalse() {
            when(request.getMethod()).thenReturn("POST");
            when(request.getServletPath()).thenReturn("/api/v1/auth/test-private");

            assertThat(filter.shouldNotFilter(request)).isFalse();
        }

        @Test
        @DisplayName("No omite rutas privadas del sistema (ej. GET /api/v1/users)")
        void shouldNotFilter_privateResource_returnsFalse() {
            when(request.getMethod()).thenReturn("GET");
            when(request.getServletPath()).thenReturn("/api/v1/users");

            assertThat(filter.shouldNotFilter(request)).isFalse();
        }

        @Test
        @DisplayName("Omite rutas públicas de recuperación de contraseña pero exige filtro en change-password")
        void shouldNotFilter_recoveryRoutesAndChangePassword() {
            when(request.getMethod()).thenReturn("POST");
            when(request.getServletPath()).thenReturn("/api/v1/auth/password-recovery/request");
            assertThat(filter.shouldNotFilter(request)).isTrue();

            when(request.getServletPath()).thenReturn("/api/v1/auth/password-recovery/confirm");
            assertThat(filter.shouldNotFilter(request)).isTrue();

            when(request.getServletPath()).thenReturn("/api/v1/auth/change-password");
            assertThat(filter.shouldNotFilter(request)).isFalse();
        }

        @Test
        @DisplayName("Resuelve correctamente el path cuando existe context path (ej. /identity)")
        void shouldNotFilter_respectsContextPath() {
            when(request.getMethod()).thenReturn("POST");
            when(request.getServletPath()).thenReturn(null);
            when(request.getContextPath()).thenReturn("/identity");
            when(request.getRequestURI()).thenReturn("/identity/api/v1/auth/refresh");

            assertThat(filter.shouldNotFilter(request)).isTrue();
        }
    }
}
