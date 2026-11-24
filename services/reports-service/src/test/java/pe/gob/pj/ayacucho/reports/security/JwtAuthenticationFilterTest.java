package pe.gob.pj.ayacucho.reports.security;

import com.nimbusds.jwt.JWTClaimsSet;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Pruebas Unitarias de JwtAuthenticationFilter en reports-service")
class JwtAuthenticationFilterTest {

    private JwtTokenValidator tokenValidator;
    private JwtAuthenticationFilter filter;
    private HttpServletRequest request;
    private HttpServletResponse response;
    private FilterChain filterChain;

    @BeforeEach
    void setUp() {
        tokenValidator = mock(JwtTokenValidator.class);
        filter = new JwtAuthenticationFilter(tokenValidator);
        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
        filterChain = mock(FilterChain.class);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Mapea roles con ROLE_ y authorities simples en SecurityContextHolder")
    void mapeaRolesYAuthoritiesCorrectamente() throws Exception {
        String token = "valid.jwt.token";
        when(request.getHeader("Authorization")).thenReturn("Bearer " + token);

        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(UUID.randomUUID().toString())
                .claim("username", "validador.judicial")
                .claim("roles", List.of("PERSONAL_VALIDADOR", "ROLE_MONITOR"))
                .claim("authorities", List.of("REPORTE_CONSULTAR"))
                .build();

        when(tokenValidator.parseAndValidateClaims(token)).thenReturn(claims);

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getName()).isEqualTo("validador.judicial");

        Set<String> authStrings = new HashSet<>();
        for (GrantedAuthority ga : auth.getAuthorities()) {
            authStrings.add(ga.getAuthority());
        }

        assertThat(authStrings).contains("ROLE_PERSONAL_VALIDADOR");
        assertThat(authStrings).contains("ROLE_MONITOR");
        assertThat(authStrings).contains("REPORTE_CONSULTAR");

        verify(filterChain).doFilter(request, response);
    }

    @Test
    @DisplayName("Token inválido o expirado limpia el SecurityContextHolder")
    void tokenInvalidoLimpiaContexto() throws Exception {
        String token = "invalid.token";
        when(request.getHeader("Authorization")).thenReturn("Bearer " + token);
        when(tokenValidator.parseAndValidateClaims(token)).thenThrow(new BadCredentialsException("Expirado"));

        filter.doFilter(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(filterChain).doFilter(request, response);
    }
}
