package pe.gob.pj.ayacucho.gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

/**
 * Configuración centralizada de Cross-Origin Resource Sharing (CORS) para el API Gateway.
 *
 * <p>Reglas perimetrales de endurecimiento:</p>
 * <ul>
 *   <li>Orígenes explícitos sin comodines ({@code *}) al emplear {@code allowCredentials(true)}.</li>
 *   <li>Encabezados permitidos acotados a los requeridos por autenticación, correlación y HTTP.</li>
 *   <li>Exposición controlada de {@code X-Correlation-Id} y {@code Content-Disposition} (descargas PDF).</li>
 * </ul>
 */
@Configuration
public class CorsConfig {

    private final String allowedOrigins;

    public CorsConfig(@Value("${app.cors.allowed-origins:http://localhost:3000,http://localhost:5173}") String allowedOrigins) {
        this.allowedOrigins = allowedOrigins;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        List<String> origins = Arrays.stream((allowedOrigins == null ? "" : allowedOrigins).split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();

        if (origins.isEmpty()) {
            throw new IllegalStateException("app.cors.allowed-origins debe especificar al menos un origen explícito.");
        }
        if (origins.stream().anyMatch(origin -> origin.contains("*"))) {
            throw new IllegalStateException(
                    "No se permiten orígenes con comodín (*) en app.cors.allowed-origins cuando allowCredentials=true.");
        }

        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(origins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of(
                "Authorization",
                "Content-Type",
                "Accept",
                "Origin",
                "X-Correlation-Id",
                "X-Requested-With",
                "Cache-Control"
        ));
        config.setExposedHeaders(List.of(
                "X-Correlation-Id",
                "Content-Disposition"
        ));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
