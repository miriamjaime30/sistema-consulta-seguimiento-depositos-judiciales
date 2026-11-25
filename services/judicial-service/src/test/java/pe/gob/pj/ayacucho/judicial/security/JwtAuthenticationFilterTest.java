package pe.gob.pj.ayacucho.judicial.security;

import com.nimbusds.jwt.JWTClaimsSet;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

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
    @DisplayName("Debe mapear roles con prefijo ROLE_ y authorities granulares sin duplicación")
    void debeMapearRolesYAuthoritiesCorrectamente() throws Exception {
        String token = "valid.jwt.token";
        when(request.getHeader("Authorization")).thenReturn("Bearer " + token);

        String subUuid = UUID.randomUUID().toString();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
            .subject(subUuid)
            .claim("username", "carlos.mendoza")
            .claim("roles", List.of("ADMINISTRADOR", "ROLE_OPERADOR")) // Uno sin ROLE_ y uno con ROLE_
            .claim("authorities", List.of("DEPOSITO_REGISTRAR", "DEPOSITO_VALIDAR"))
            .build();

        when(tokenValidator.parseAndValidateClaims(token)).thenReturn(claims);

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(auth);
        assertEquals(subUuid, auth.getName());
        assertTrue(auth.getPrincipal() instanceof JudicialUserPrincipal);
        JudicialUserPrincipal principal = (JudicialUserPrincipal) auth.getPrincipal();
        assertEquals(UUID.fromString(subUuid), principal.idUsuario());
        assertEquals("carlos.mendoza", principal.username());

        Set<String> authorityStrings = new HashSet<>();
        for (GrantedAuthority ga : auth.getAuthorities()) {
            authorityStrings.add(ga.getAuthority());
        }

        // Verifica normalización a ROLE_
        assertTrue(authorityStrings.contains("ROLE_ADMINISTRADOR"));
        assertTrue(authorityStrings.contains("ROLE_OPERADOR"));
        assertFalse(authorityStrings.contains("ROLE_ROLE_OPERADOR")); // No duplicado

        // Verifica permisos granulares
        assertTrue(authorityStrings.contains("DEPOSITO_REGISTRAR"));
        assertTrue(authorityStrings.contains("DEPOSITO_VALIDAR"));

        // Verifica que no se inyectó ROLE_BENEFICIARIO
        assertFalse(authorityStrings.contains("ROLE_BENEFICIARIO"));

        verify(filterChain).doFilter(request, response);
    }

    @Test
    @DisplayName("Debe limpiar el SecurityContextHolder si el validador arroja BadCredentialsException")
    void debeLimpiarContextoSiTokenInvalido() throws Exception {
        String token = "invalid.jwt.token";
        when(request.getHeader("Authorization")).thenReturn("Bearer " + token);
        when(tokenValidator.parseAndValidateClaims(token))
            .thenThrow(new BadCredentialsException("Token expirado o firma inválida"));

        filter.doFilter(request, response, filterChain);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(filterChain).doFilter(request, response);
    }

    @Test
    @DisplayName("Debe ignorar peticiones sin cabecera Authorization o sin prefijo Bearer")
    void debeIgnorarPeticionesSinBearer() throws Exception {
        when(request.getHeader("Authorization")).thenReturn(null);

        filter.doFilter(request, response, filterChain);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(tokenValidator, never()).parseAndValidateClaims(anyString());
        verify(filterChain).doFilter(request, response);
    }

    @Test
    @DisplayName("Debe ignorar cabecera Bearer vacía sin invocar al validador")
    void debeIgnorarBearerVacio() throws Exception {
        when(request.getHeader("Authorization")).thenReturn("Bearer   ");

        filter.doFilter(request, response, filterChain);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(tokenValidator, never()).parseAndValidateClaims(anyString());
        verify(filterChain).doFilter(request, response);
    }
}
