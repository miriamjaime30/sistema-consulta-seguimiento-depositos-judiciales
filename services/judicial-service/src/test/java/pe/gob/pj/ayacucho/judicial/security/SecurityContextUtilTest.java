package pe.gob.pj.ayacucho.judicial.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("SecurityContextUtil — Pruebas Unitarias de Extracción de Identidad UUID")
class SecurityContextUtilTest {

    @Test
    @DisplayName("Extrae UUID y username correctamente desde JudicialUserPrincipal")
    void extraeDesdeJudicialUserPrincipal() {
        UUID expectedUuid = UUID.randomUUID();
        String expectedUsername = "carlos.mendoza";

        JudicialUserPrincipal principal = new JudicialUserPrincipal(expectedUuid, expectedUsername);
        Authentication auth = new UsernamePasswordAuthenticationToken(
                principal,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_PERSONAL_JUDICIAL"))
        );

        UUID actualUuid = SecurityContextUtil.getAuthenticatedUserId(auth);
        String actualUsername = SecurityContextUtil.getAuthenticatedUsername(auth);
        JudicialUserPrincipal extractedPrincipal = SecurityContextUtil.getPrincipal(auth);

        assertThat(actualUuid).isEqualTo(expectedUuid);
        assertThat(actualUsername).isEqualTo(expectedUsername);
        assertThat(extractedPrincipal).isEqualTo(principal);
        assertThat(auth.getName()).isEqualTo(expectedUuid.toString());
    }

    @Test
    @DisplayName("Extrae UUID desde auth.getName() si es un UUID válido (compatibilidad retroactiva)")
    void extraeDesdeAuthNameSiEsUuid() {
        UUID expectedUuid = UUID.randomUUID();
        Authentication auth = mock(Authentication.class);
        when(auth.isAuthenticated()).thenReturn(true);
        when(auth.getPrincipal()).thenReturn("otro-objeto");
        when(auth.getName()).thenReturn(expectedUuid.toString());

        UUID actualUuid = SecurityContextUtil.getAuthenticatedUserId(auth);
        assertThat(actualUuid).isEqualTo(expectedUuid);
    }

    @Test
    @DisplayName("Lanza BadCredentialsException si auth.getName() es alfanumérico no-UUID")
    void lanzaBadCredentialsSiAuthNameEsAlfanumerico() {
        Authentication auth = mock(Authentication.class);
        when(auth.isAuthenticated()).thenReturn(true);
        when(auth.getPrincipal()).thenReturn("carlos.mendoza");
        when(auth.getName()).thenReturn("carlos.mendoza");

        assertThatThrownBy(() -> SecurityContextUtil.getAuthenticatedUserId(auth))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("no posee formato UUID válido");
    }

    @Test
    @DisplayName("Lanza BadCredentialsException si authentication es nulo")
    void lanzaBadCredentialsSiAuthEsNulo() {
        assertThatThrownBy(() -> SecurityContextUtil.getAuthenticatedUserId(null))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("No existe una sesión autenticada válida");

        assertThatThrownBy(() -> SecurityContextUtil.getAuthenticatedUsername(null))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("No existe una sesión autenticada válida");

        assertThatThrownBy(() -> SecurityContextUtil.getPrincipal(null))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("No existe una sesión autenticada válida");
    }

    @Test
    @DisplayName("Lanza BadCredentialsException si authentication no está autenticado")
    void lanzaBadCredentialsSiNoAutenticado() {
        Authentication auth = mock(Authentication.class);
        when(auth.isAuthenticated()).thenReturn(false);

        assertThatThrownBy(() -> SecurityContextUtil.getAuthenticatedUserId(auth))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("No existe una sesión autenticada válida");
    }

    @Test
    @DisplayName("Garantiza que nunca se retorne el UUID vacío o de fallback")
    void nuncaRetornaUuidVacio() {
        UUID emptyUuid = UUID.fromString("00000000-0000-0000-0000-000000000000");

        Authentication auth = mock(Authentication.class);
        when(auth.isAuthenticated()).thenReturn(true);
        when(auth.getPrincipal()).thenReturn(null);
        when(auth.getName()).thenReturn("");

        assertThatThrownBy(() -> SecurityContextUtil.getAuthenticatedUserId(auth))
                .isInstanceOf(BadCredentialsException.class);
    }
}
