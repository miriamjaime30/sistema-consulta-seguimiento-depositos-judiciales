package pe.gob.pj.ayacucho.identity.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Configuración base de Spring Security para identity-service (RF-06, CA-06.1).
 *
 * <p>En el alcance acotado de TASK-ID-09:
 * <ul>
 *   <li>Permite acceso anónimo exclusivamente a {@code GET /.well-known/jwks.json}.</li>
 *   <li>Establece política de sesiones STATELESS (sin cookies ni estado HTTP de sesión).</li>
 *   <li>Deshabilita CSRF por tratarse de una API REST sin estado basada en tokens.</li>
 *   <li>Mantiene protegidas todas las demás solicitudes mediante {@code authenticated()}.</li>
 * </ul>
 *
 * <p><strong>Nota de alcance:</strong> Esta configuración es mínima y está preparada
 * para ser ampliada en TASK-ID-12, donde se incorporarán el {@code JwtAuthenticationFilter},
 * los endpoints de autenticación pública ({@code /api/v1/auth/**}), Actuator y las reglas RBAC.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET, "/.well-known/jwks.json").permitAll()
                .anyRequest().authenticated()
            );

        return http.build();
    }
}
