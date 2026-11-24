package pe.gob.pj.ayacucho.gateway.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import pe.gob.pj.ayacucho.gateway.filter.CorrelationIdGlobalFilter;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Manejador de acceso denegado reactivo que responde en formato RFC 7807 (Problem Details).
 */
@Component
public class ProblemDetailsAccessDeniedHandler implements ServerAccessDeniedHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemDetailsAccessDeniedHandler.class);
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, AccessDeniedException denied) {
        log.warn("Acceso denegado en {}: {}", exchange.getRequest().getPath(), denied.getMessage());

        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.FORBIDDEN);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);

        String correlationId = exchange.getAttribute(CorrelationIdGlobalFilter.CORRELATION_ID_ATTR);
        if (correlationId == null) {
            correlationId = exchange.getRequest().getHeaders().getFirst(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER);
        }
        if (correlationId == null || !CorrelationIdGlobalFilter.isValidCorrelationId(correlationId)) {
            correlationId = UUID.randomUUID().toString();
        }
        response.getHeaders().set(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, correlationId);

        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", "https://pj.ayacucho.gob.pe/errors/forbidden");
        problem.put("title", "Acceso denegado");
        problem.put("status", HttpStatus.FORBIDDEN.value());
        problem.put("detail", "No tiene permisos suficientes para acceder a este recurso.");
        problem.put("instance", exchange.getRequest().getPath().value());
        problem.put("timestamp", Instant.now().toString());
        problem.put("correlationId", correlationId);

        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(problem);
        } catch (JsonProcessingException e) {
            bytes = ("{\"status\":403,\"title\":\"Acceso denegado\",\"correlationId\":\"" + correlationId + "\"}").getBytes(StandardCharsets.UTF_8);
        }

        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }
}
