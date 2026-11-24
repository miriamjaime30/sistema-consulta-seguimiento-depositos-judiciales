package pe.gob.pj.ayacucho.gateway.handler;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import pe.gob.pj.ayacucho.gateway.filter.CorrelationIdGlobalFilter;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeoutException;

/**
 * Manejador global de excepciones reactivas del API Gateway.
 *
 * Captura fallos de conectividad hacia microservicios (503 Service Unavailable),
 * agotamiento de tiempos de espera (504 Gateway Timeout) y errores HTTP estándar,
 * respondiendo con un payload uniforme RFC 7807 (Problem Details).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GatewayErrorWebExceptionHandler implements ErrorWebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayErrorWebExceptionHandler.class);
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        ServerHttpResponse response = exchange.getResponse();

        if (response.isCommitted()) {
            return Mono.error(ex);
        }

        HttpStatus status;
        String title;
        String detail;
        String type;

        if (isTimeout(ex)) {
            status = HttpStatus.GATEWAY_TIMEOUT;
            title = "Tiempo de espera agotado";
            detail = "El servicio de destino no respondió en el tiempo establecido.";
            type = "https://pj.ayacucho.gob.pe/errors/gateway-timeout";
            log.warn("Gateway timeout (504) en {}: {}", exchange.getRequest().getPath(), ex.getMessage());
        } else if (isConnectionFailure(ex)) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
            title = "Servicio no disponible";
            detail = "El servicio de destino no se encuentra disponible temporalmente.";
            type = "https://pj.ayacucho.gob.pe/errors/service-unavailable";
            log.warn("Servicio downstream no disponible (503) en {}: {}", exchange.getRequest().getPath(), ex.getMessage());
        } else if (ex instanceof ResponseStatusException rse) {
            HttpStatus resolved = HttpStatus.resolve(rse.getStatusCode().value());
            status = (resolved != null) ? resolved : HttpStatus.INTERNAL_SERVER_ERROR;
            title = status.getReasonPhrase();
            detail = rse.getReason() != null ? rse.getReason() : ex.getMessage();
            type = "https://pj.ayacucho.gob.pe/errors/" + status.value();
            log.warn("Excepción de estado HTTP ({}) en {}: {}", status, exchange.getRequest().getPath(), ex.getMessage());
        } else {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
            title = "Error interno del Gateway";
            detail = "Ocurrió un error inesperado al procesar la solicitud en el Gateway.";
            type = "https://pj.ayacucho.gob.pe/errors/internal-server-error";
            log.error("Excepción no controlada en Gateway para ruta {}", exchange.getRequest().getPath(), ex);
        }

        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);

        String correlationId = exchange.getAttribute(CorrelationIdGlobalFilter.CORRELATION_ID_ATTR);
        if (correlationId == null) {
            correlationId = exchange.getRequest().getHeaders().getFirst(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER);
        }
        if (correlationId != null) {
            response.getHeaders().set(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, correlationId);
        }

        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", type);
        problem.put("title", title);
        problem.put("status", status.value());
        problem.put("detail", detail);
        problem.put("instance", exchange.getRequest().getPath().value());
        problem.put("timestamp", Instant.now().toString());
        if (correlationId != null) {
            problem.put("correlationId", correlationId);
        }

        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(problem);
        } catch (JsonProcessingException e) {
            bytes = ("{\"status\":" + status.value() + ",\"title\":\"" + title + "\"}").getBytes(StandardCharsets.UTF_8);
        }

        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }

    private boolean isTimeout(Throwable ex) {
        if (ex instanceof TimeoutException || ex instanceof io.netty.handler.timeout.TimeoutException) {
            return true;
        }
        if (ex instanceof ResponseStatusException rse && rse.getStatusCode() == HttpStatus.GATEWAY_TIMEOUT) {
            return true;
        }
        return ex.getCause() != null && isTimeout(ex.getCause());
    }

    private boolean isConnectionFailure(Throwable ex) {
        if (ex instanceof ConnectException || ex instanceof io.netty.channel.ConnectTimeoutException) {
            return true;
        }
        if (ex instanceof ResponseStatusException rse && rse.getStatusCode() == HttpStatus.SERVICE_UNAVAILABLE) {
            return true;
        }
        String className = ex.getClass().getName();
        if (className.contains("AnnotatedConnectException")) {
            return true;
        }
        return ex.getCause() != null && isConnectionFailure(ex.getCause());
    }
}
