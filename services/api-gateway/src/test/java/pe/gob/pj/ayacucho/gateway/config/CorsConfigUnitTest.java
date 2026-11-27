package pe.gob.pj.ayacucho.gateway.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CorsConfigUnitTest {

    @Test
    @DisplayName("Rechaza comodín (*) en orígenes permitidos cuando allowCredentials es true")
    void rejectsWildcardOriginWithCredentials() {
        CorsConfig wildcardOnly = new CorsConfig("*");
        assertThatThrownBy(wildcardOnly::corsConfigurationSource)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("comodín");

        CorsConfig mixedWildcard = new CorsConfig("http://localhost:3000,https://*.ayacucho.gob.pe");
        assertThatThrownBy(mixedWildcard::corsConfigurationSource)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("comodín");
    }

    @Test
    @DisplayName("Rechaza lista vacía de orígenes permitidos")
    void rejectsEmptyOrigins() {
        CorsConfig empty = new CorsConfig(" , ");
        assertThatThrownBy(empty::corsConfigurationSource)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("al menos un origen");
    }

    @Test
    @DisplayName("Expone Content-Disposition y X-Correlation-Id y acota allowedHeaders sin comodín ni X-Diagnostic-Key")
    void configuresStrictAllowedHeadersAndPdfExposedHeaders() {
        CorsConfigurationSource source = new CorsConfig("http://localhost:3000, http://localhost:5173")
                .corsConfigurationSource();

        CorsConfiguration config = source.getCorsConfiguration(
                MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/reports/test").build()));

        assertThat(config).isNotNull();
        assertThat(config.getAllowCredentials()).isTrue();
        assertThat(config.getAllowedOrigins()).containsExactly("http://localhost:3000", "http://localhost:5173");
        assertThat(config.getAllowedHeaders())
                .contains("Authorization", "Content-Type", "X-Correlation-Id", "Accept", "Origin")
                .doesNotContain("*", "X-Diagnostic-Key", "X-Roles", "X-Authorities");
        assertThat(config.getExposedHeaders())
                .containsExactlyInAnyOrder("X-Correlation-Id", "Content-Disposition");
    }
}
