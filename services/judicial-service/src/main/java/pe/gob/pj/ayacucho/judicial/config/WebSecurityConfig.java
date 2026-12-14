package pe.gob.pj.ayacucho.judicial.config;

import pe.gob.pj.ayacucho.judicial.security.JudicialAccessDeniedHandler;
import pe.gob.pj.ayacucho.judicial.security.JudicialAuthenticationEntryPoint;
import pe.gob.pj.ayacucho.judicial.security.JwtAuthenticationFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
public class WebSecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final JudicialAuthenticationEntryPoint authenticationEntryPoint;
    private final JudicialAccessDeniedHandler accessDeniedHandler;

    public WebSecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            JudicialAuthenticationEntryPoint authenticationEntryPoint,
            JudicialAccessDeniedHandler accessDeniedHandler) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.authenticationEntryPoint = authenticationEntryPoint;
        this.accessDeniedHandler = accessDeniedHandler;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(authenticationEntryPoint)
                .accessDeniedHandler(accessDeniedHandler)
            )
            .authorizeHttpRequests(auth -> auth
                // Actuator (M2): solo la sonda de salud es pública y únicamente por GET;
                // sin rol ADMINISTRADOR expone solo el estado agregado (management.endpoint.health.roles)
                .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                // Índice, info, prometheus y cualquier otro endpoint Actuator: solo ADMINISTRADOR
                .requestMatchers("/actuator", "/actuator/**").hasRole("ADMINISTRADOR")
                // Toda consulta procesal y de depósitos requiere autenticación JWT válida con permiso granular específico
                .anyRequest().authenticated()
            )
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
