package pe.gob.pj.ayacucho.reports.security;

import com.nimbusds.jwt.JWTClaimsSet;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Filtro de autenticación para reports-service.
 * Intercepta peticiones con header Authorization: Bearer <JWT>
 * y mapea roles a 'ROLE_*' y authorities a permisos simples.
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    private final JwtTokenValidator tokenValidator;

    public JwtAuthenticationFilter(JwtTokenValidator tokenValidator) {
        this.tokenValidator = Objects.requireNonNull(tokenValidator, "tokenValidator no puede ser nulo");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String authHeader = request.getHeader("Authorization");

        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7).trim();
            try {
                JWTClaimsSet claims = tokenValidator.parseAndValidateClaims(token);

                String subject = claims.getSubject();
                String username = claims.getStringClaim("username");
                String principal = username != null ? username : subject;

                Set<GrantedAuthority> authorities = new HashSet<>();

                // Extraer y normalizar roles con prefijo ROLE_ (ej. ROLE_ADMINISTRADOR)
                List<String> roles = claims.getStringListClaim("roles");
                if (roles != null) {
                    for (String r : roles) {
                        if (r != null && !r.isBlank()) {
                            String roleName = r.trim().toUpperCase();
                            if (!roleName.startsWith("ROLE_")) {
                                roleName = "ROLE_" + roleName;
                            }
                            authorities.add(new SimpleGrantedAuthority(roleName));
                        }
                    }
                }

                // Extraer permisos granulares de Identity (ej. REPORTE_CONSULTAR)
                List<String> perms = claims.getStringListClaim("authorities");
                if (perms != null) {
                    for (String p : perms) {
                        if (p != null && !p.isBlank()) {
                            authorities.add(new SimpleGrantedAuthority(p.trim().toUpperCase()));
                        }
                    }
                }

                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(principal, null, authorities);
                authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));

                SecurityContextHolder.getContext().setAuthentication(authentication);

            } catch (Exception ex) {
                log.debug("Token JWT no válido o no verificable: {}", ex.getMessage());
                SecurityContextHolder.clearContext();
            }
        }

        filterChain.doFilter(request, response);
    }
}
