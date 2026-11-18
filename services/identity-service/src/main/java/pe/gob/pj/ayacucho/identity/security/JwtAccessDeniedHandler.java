package pe.gob.pj.ayacucho.identity.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Manejador de acceso denegado de Spring Security para identity-service (RF-05, RNF-SEC-06, {@code design.md} §5).
 *
 * <p>Maneja solicitudes de usuarios autenticados que carecen de los roles o permisos suficientes
 * requeridos para ejecutar una operación protegida (RBAC), retornando una respuesta estándar
 * HTTP 403 Forbidden bajo el formato RFC 7807 (Problem Details for HTTP APIs).
 *
 * <p>Diferenciación estricta:
 * <ul>
 *   <li>HTTP 401: Usuario no autenticado o token inválido (manejado por {@link JwtAuthenticationEntryPoint}).</li>
 *   <li>HTTP 403: Usuario autenticado pero sin privilegios suficientes (manejado por este componente).</li>
 * </ul>
 */
@Component
public class JwtAccessDeniedHandler implements AccessDeniedHandler {

    private static final Logger log = LoggerFactory.getLogger(JwtAccessDeniedHandler.class);

    private static final URI PROBLEM_TYPE = URI.create("https://pj.ayacucho.gob.pe/errors/forbidden");
    private static final String PROBLEM_TITLE = "Acceso denegado";
    private static final String PROBLEM_DETAIL =
            "No cuenta con los privilegios requeridos para acceder a este recurso.";

    private final ObjectMapper objectMapper;

    public JwtAccessDeniedHandler(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
    }

    @Override
    public void handle(HttpServletRequest request,
                       HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        log.warn("Acceso prohibido (HTTP 403) por privilegios insuficientes en URI: {} [método: {}]",
                request.getRequestURI(), request.getMethod());

        if (response.isCommitted()) {
            log.warn("La respuesta ya fue confirmada, no se puede escribir el ProblemDetail 403");
            return;
        }

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, PROBLEM_DETAIL);
        problem.setType(PROBLEM_TYPE);
        problem.setTitle(PROBLEM_TITLE);
        problem.setInstance(URI.create(request.getRequestURI()));

        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());

        objectMapper.writeValue(response.getWriter(), problem);
    }
}
