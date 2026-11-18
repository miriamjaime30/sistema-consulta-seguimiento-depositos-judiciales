package pe.gob.pj.ayacucho.identity.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Punto de entrada de autenticación de Spring Security para identity-service (RF-05, RNF-SEC-06, {@code design.md} §5).
 *
 * <p>Maneja accesos no autenticados o solicitudes con tokens de acceso inválidos, expirados,
 * malformados o con firma/claves desconocidas, retornando una respuesta estándar HTTP 401 Unauthorized
 * bajo el formato RFC 7807 (Problem Details for HTTP APIs).
 *
 * <p>Garantía de seguridad (RNF-SEC-06): No divulga material criptográfico, tokens completos ni
 * trazas internas en el cuerpo de la respuesta ni en los logs.
 */
@Component
public class JwtAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationEntryPoint.class);

    private static final URI PROBLEM_TYPE = URI.create("https://pj.ayacucho.gob.pe/errors/unauthorized");
    private static final String PROBLEM_TITLE = "No autenticado";
    private static final String PROBLEM_DETAIL =
            "Acceso denegado: se requiere un token de acceso válido para acceder a este recurso.";

    private final ObjectMapper objectMapper;

    public JwtAuthenticationEntryPoint(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
    }

    @Override
    public void commence(HttpServletRequest request,
                         HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        log.warn("Solicitud no autenticada rechazada (HTTP 401) en URI: {} [método: {}]",
                request.getRequestURI(), request.getMethod());

        if (response.isCommitted()) {
            log.warn("La respuesta ya fue confirmada, no se puede escribir el ProblemDetail 401");
            return;
        }

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, PROBLEM_DETAIL);
        problem.setType(PROBLEM_TYPE);
        problem.setTitle(PROBLEM_TITLE);
        problem.setInstance(URI.create(request.getRequestURI()));

        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());

        objectMapper.writeValue(response.getWriter(), problem);
    }
}
