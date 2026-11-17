package pe.gob.pj.ayacucho.identity.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Pruebas Unitarias: JwtProperties (DT-07, OBS-01)")
class JwtPropertiesTest {

    @Test
    @DisplayName("Debe contener valores predeterminados conformes a DT-07 y OBS-01")
    void defaultValuesConformToSpecifications() {
        JwtProperties properties = new JwtProperties();

        // DT-07: Access token estrictamente 15 minutos (900 segundos)
        assertThat(properties.getAccessTokenExpirationSeconds()).isEqualTo(900);

        // OBS-01: Refresh token predeterminado configurable de 7 días
        assertThat(properties.getRefreshTokenExpirationDays()).isEqualTo(7);

        // Issuer institucional
        assertThat(properties.getIssuer()).isEqualTo("https://pj.ayacucho.gob.pe/identity");
    }

    @Test
    @DisplayName("Permite parametrizar valores mediante setters")
    void allowCustomConfiguration() {
        JwtProperties properties = new JwtProperties();
        properties.setAccessTokenExpirationSeconds(1800);
        properties.setRefreshTokenExpirationDays(14);
        properties.setIssuer("https://custom.issuer.local");

        assertThat(properties.getAccessTokenExpirationSeconds()).isEqualTo(1800);
        assertThat(properties.getRefreshTokenExpirationDays()).isEqualTo(14);
        assertThat(properties.getIssuer()).isEqualTo("https://custom.issuer.local");
    }
}
