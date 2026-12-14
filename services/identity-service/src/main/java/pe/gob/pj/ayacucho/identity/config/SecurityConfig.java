package pe.gob.pj.ayacucho.identity.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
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
import pe.gob.pj.ayacucho.identity.security.JwtAccessDeniedHandler;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationEntryPoint;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationFilter;

import java.util.Objects;

/**
 * Configuración central de Spring Security para identity-service (RF-01, RF-02, RF-03, RF-05, RF-06, CA-05.4, TASK-ID-12).
 *
 * <p>Políticas y componentes configurados:
 * <ul>
 *   <li>Sesiones estrictamente sin estado ({@link SessionCreationPolicy#STATELESS}).</li>
 *   <li>Deshabilitación de CSRF por arquitectura REST stateless basada en Bearer JWT.</li>
 *   <li>Habilitación de autorización a nivel de método mediante {@link EnableMethodSecurity} (soporta {@code @PreAuthorize}).</li>
 *   <li>Manejo centralizado de errores de autenticación y autorización con RFC 7807 (Problem Details):
 *       <ul>
 *         <li>{@link JwtAuthenticationEntryPoint}: Retorna HTTP 401 para peticiones no autenticadas o con tokens inválidos.</li>
 *         <li>{@link JwtAccessDeniedHandler}: Retorna HTTP 403 para usuarios autenticados sin privilegios suficientes.</li>
 *       </ul>
 *   </li>
 *   <li>Rutas públicas explícitas autorizadas por el SDD:
 *       <ul>
 *         <li>{@code GET /.well-known/jwks.json}: Claves públicas JWKS para verificación descentralizada (RF-06).</li>
 *         <li>{@code POST /api/v1/auth/login}: Inicio de sesión (RF-01).</li>
 *         <li>{@code POST /api/v1/auth/refresh}: Renovación con rotación de Refresh Token (RF-03).</li>
 *         <li>{@code GET /actuator/health}: Sonda de salud pública; sin rol ADMINISTRADOR solo expone el estado agregado
 *             (sin componentes ni detalles), según {@code management.endpoint.health.roles} (M2).</li>
 *       </ul>
 *   </li>
 *   <li>Endpoints Actuator restringidos al rol ADMINISTRADOR (M2, revisa H-ID12-02/DT-10): {@code /actuator} (índice),
 *       {@code /actuator/info}, {@code /actuator/prometheus} y cualquier otra ruta {@code /actuator/**}.</li>
 *   <li>Protección estricta de {@code POST /api/v1/auth/logout} y de cualquier otra ruta ({@code anyRequest().authenticated()}),
 *       exigiendo Access Token JWT válido para cierre de sesión y validación de titularidad (TASK-RBAC-02 §2.5).</li>
 *   <li>Incorporación del filtro {@link JwtAuthenticationFilter} antes de {@link UsernamePasswordAuthenticationFilter}.</li>
 *   <li>Desactivación del registro duplicado de {@link JwtAuthenticationFilter} en el contenedor de servlets
 *       mediante {@link FilterRegistrationBean#setEnabled(false)}.</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final JwtAuthenticationEntryPoint authenticationEntryPoint;
    private final JwtAccessDeniedHandler accessDeniedHandler;

    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            JwtAuthenticationEntryPoint authenticationEntryPoint,
            JwtAccessDeniedHandler accessDeniedHandler) {
        this.jwtAuthenticationFilter = Objects.requireNonNull(jwtAuthenticationFilter, "jwtAuthenticationFilter no puede ser nulo");
        this.authenticationEntryPoint = Objects.requireNonNull(authenticationEntryPoint, "authenticationEntryPoint no puede ser nulo");
        this.accessDeniedHandler = Objects.requireNonNull(accessDeniedHandler, "accessDeniedHandler no puede ser nulo");
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint(authenticationEntryPoint)
                .accessDeniedHandler(accessDeniedHandler)
            )
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET, "/.well-known/jwks.json").permitAll()
                .requestMatchers(HttpMethod.POST,
                        "/api/v1/auth/login",
                        "/api/v1/auth/refresh",
                        "/api/v1/auth/password-recovery/request",
                        "/api/v1/auth/password-recovery/confirm").permitAll()
                // Actuator (M2): solo la sonda de salud es pública y únicamente por GET
                .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                // Índice, info, prometheus y cualquier otro endpoint Actuator: solo ADMINISTRADOR
                .requestMatchers("/actuator", "/actuator/**").hasRole("ADMINISTRADOR")
                .anyRequest().authenticated()
            )
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public FilterRegistrationBean<JwtAuthenticationFilter> jwtFilterRegistration(JwtAuthenticationFilter filter) {
        FilterRegistrationBean<JwtAuthenticationFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}
