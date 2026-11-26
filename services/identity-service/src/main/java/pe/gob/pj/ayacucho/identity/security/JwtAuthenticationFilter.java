package pe.gob.pj.ayacucho.identity.security;

import com.nimbusds.jwt.JWTClaimsSet;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import pe.gob.pj.ayacucho.identity.exception.InvalidTokenException;

import java.io.IOException;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Filtro de autenticación JWT de Spring Security para el microservicio de identidad (RF-05, RNF-SEC-02, TASK-ID-12).
 *
 * <p>Responsabilidades arquitectónicas:
 * <ul>
 *   <li>Intercepta solicitudes HTTP extrayendo el Bearer Token del encabezado {@code Authorization}.</li>
 *   <li>Ejecuta validación criptográfica <strong>100% local y en memoria</strong> mediante {@link TokenService#validateAndParseAccessToken(String)}
 *       empleando las claves públicas publicadas en {@link RsaKeyProvider}.</li>
 *   <li><strong>Aislamiento estricto (Restricciones arquitectónicas 1-3):</strong> No realiza llamadas remotas,
 *       no consulta PostgreSQL ni consulta Redis durante la validación del Access Token.</li>
 *   <li>Convierte los claims {@code roles} y {@code authorities} del JWT en instancias de {@link GrantedAuthority}:
 *       los roles se mapean con prefijo {@code ROLE_} y los permisos conservan su código exacto.</li>
 *   <li>Establece el {@link SecurityContextHolder} con un {@link UsernamePasswordAuthenticationToken} cuyo principal
 *       es un {@link UserPrincipal} inmutable.</li>
 *   <li>Si el token es inválido, ha expirado o tiene firma corrupta, limpia el contexto y delega inmediatamente
 *       en {@link JwtAuthenticationEntryPoint} para responder con HTTP 401 bajo RFC 7807.</li>
 *   <li>Si la solicitud no contiene encabezado Bearer, permite continuar la cadena de filtros para que las rutas
 *       públicas procesen la petición o las rutas protegidas sean rechazadas por el control de acceso de Spring Security.</li>
 *   <li>Cumplimiento de privacidad (RNF-SEC-06): Jamás registra tokens completos ni datos sensibles en logs.</li>
 * </ul>
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);
    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String ROLE_PREFIX = "ROLE_";

    private final TokenService tokenService;
    private final JwtAuthenticationEntryPoint authenticationEntryPoint;

    public JwtAuthenticationFilter(TokenService tokenService,
                                   JwtAuthenticationEntryPoint authenticationEntryPoint) {
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService no puede ser nulo");
        this.authenticationEntryPoint = Objects.requireNonNull(authenticationEntryPoint, "authenticationEntryPoint no puede ser nulo");
    }

    /**
     * Determina si el filtro debe omitirse para la solicitud entrante (H-ID12-01).
     * <p>
     * Excluye estrictamente las 4 combinaciones públicas autorizadas por el SDD para evitar
     * que un access token expirado o corrupto enviado en la cabecera {@code Authorization}
     * bloquee las operaciones de inicio de sesión, rotación (refresh) o cierre de sesión (logout).
     */
    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String method = request.getMethod();
        String path = resolveRequestPath(request);

        if ("GET".equalsIgnoreCase(method) && "/.well-known/jwks.json".equals(path)) {
            return true;
        }

        if ("POST".equalsIgnoreCase(method)) {
            return "/api/v1/auth/login".equals(path)
                    || "/api/v1/auth/refresh".equals(path)
                    || "/api/v1/auth/password-recovery/request".equals(path)
                    || "/api/v1/auth/password-recovery/confirm".equals(path);
        }

        return false;
    }

    /**
     * Resuelve la ruta relativa al contexto de la aplicación para comparación segura de endpoints.
     */
    private String resolveRequestPath(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        String pathInfo = request.getPathInfo();
        if (servletPath != null && !servletPath.isEmpty()) {
            return pathInfo != null ? servletPath + pathInfo : servletPath;
        }
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        String authHeader = request.getHeader(AUTHORIZATION_HEADER);

        // Si no hay encabezado o no es un Bearer Token, continuar la cadena de filtros
        if (authHeader == null || !authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            filterChain.doFilter(request, response);
            return;
        }

        String rawToken = authHeader.substring(BEARER_PREFIX.length()).trim();
        if (rawToken.isEmpty()) {
            log.warn("Solicitud con encabezado Bearer vacío en URI: {}", request.getRequestURI());
            SecurityContextHolder.clearContext();
            authenticationEntryPoint.commence(request, response,
                    new BadCredentialsException("El token de acceso Bearer no puede estar vacío"));
            return;
        }

        try {
            // Validación criptográfica local (RS256, kid, firma, iss, exp y claims obligatorios)
            JWTClaimsSet claimsSet = tokenService.validateAndParseAccessToken(rawToken);

            UUID idUsuario;
            try {
                idUsuario = UUID.fromString(claimsSet.getSubject());
            } catch (IllegalArgumentException e) {
                throw new InvalidTokenException("El claim 'sub' no representa un UUID válido", e);
            }

            String username = claimsSet.getStringClaim("username");
            String correo = claimsSet.getStringClaim("correo");

            List<String> rawRoles;
            List<String> rawAuthorities;
            try {
                rawRoles = claimsSet.getStringListClaim("roles");
                rawAuthorities = claimsSet.getStringListClaim("authorities");
            } catch (ParseException e) {
                throw new InvalidTokenException("Formato inválido en los claims de roles o authorities", e);
            }

            List<GrantedAuthority> grantedAuthorities = mapClaimsToAuthorities(rawRoles, rawAuthorities);

            Set<String> rolesSet = rawRoles != null ? Set.copyOf(rawRoles) : Collections.emptySet();
            Set<String> authoritiesSet = rawAuthorities != null ? Set.copyOf(rawAuthorities) : Collections.emptySet();

            UserPrincipal principal = new UserPrincipal(
                    idUsuario,
                    username,
                    correo,
                    rolesSet,
                    authoritiesSet
            );

            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                    principal,
                    null,
                    Collections.unmodifiableList(grantedAuthorities)
            );
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));

            SecurityContextHolder.getContext().setAuthentication(authentication);

        } catch (InvalidTokenException e) {
            SecurityContextHolder.clearContext();
            log.warn("Fallo de autenticación JWT [URI: {}]: {}", request.getRequestURI(), e.getMessage());
            authenticationEntryPoint.commence(request, response,
                    new BadCredentialsException(e.getMessage(), e));
            return;
        } catch (Exception e) {
            SecurityContextHolder.clearContext();
            log.error("Error inesperado procesando token JWT [URI: {}]", request.getRequestURI(), e);
            authenticationEntryPoint.commence(request, response,
                    new BadCredentialsException("Error al validar el token de autenticación", e));
            return;
        }

        filterChain.doFilter(request, response);
    }

    /**
     * Mapea los roles y permisos del token JWT en autoridades de Spring Security.
     * <p>
     * - Cada rol recibe el prefijo {@code ROLE_} (ej. {@code ADMINISTRADOR} -> {@code ROLE_ADMINISTRADOR})
     *   para habilitar expresiones como {@code hasRole('ADMINISTRADOR')}.
     * - Cada permiso conserva su código exacto (ej. {@code USUARIO_CREAR})
     *   para habilitar expresiones como {@code hasAuthority('USUARIO_CREAR')}.
     */
    private List<GrantedAuthority> mapClaimsToAuthorities(List<String> roles, List<String> permissions) {
        List<GrantedAuthority> authorities = new ArrayList<>();

        if (roles != null) {
            for (String role : roles) {
                if (role != null && !role.trim().isEmpty()) {
                    String trimmed = role.trim();
                    String roleAuthority = trimmed.startsWith(ROLE_PREFIX) ? trimmed : ROLE_PREFIX + trimmed;
                    authorities.add(new SimpleGrantedAuthority(roleAuthority));
                }
            }
        }

        if (permissions != null) {
            for (String perm : permissions) {
                if (perm != null && !perm.trim().isEmpty()) {
                    authorities.add(new SimpleGrantedAuthority(perm.trim()));
                }
            }
        }

        return authorities;
    }
}
