package pe.gob.pj.ayacucho.gateway.filter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Filtro web reactivo y global que gestiona la trazabilidad mediante Correlation ID (X-Correlation-Id).
 *
 * Implementa WebFilter (para ejecutarse antes de Spring Security) y GlobalFilter (para Spring Cloud Gateway).
 * - Si la solicitud entrante contiene un X-Correlation-Id válido (alfanumérico y guiones, 8-64 caracteres),
 *   lo acepta y propaga.
 * - Si no existe o contiene caracteres inválidos, genera un nuevo UUID v4.
 * - Propaga el encabezado hacia los microservicios downstream en la solicitud mutada.
 * - Añade el encabezado a la respuesta HTTP retornada al cliente.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdGlobalFilter implements WebFilter, GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(CorrelationIdGlobalFilter.class);

    public static final String CORRELATION_ID_HEADER = "X-Correlation-Id";
    public static final String CORRELATION_ID_ATTR = "X-Correlation-Id";

    private static final Pattern VALID_CORRELATION_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9-]{8,64}$");

    public static boolean isValidCorrelationId(String id) {
        return id != null && VALID_CORRELATION_ID_PATTERN.matcher(id.trim()).matches();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        return processCorrelationId(exchange, mutatedExchange -> chain.filter(mutatedExchange));
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return processCorrelationId(exchange, mutatedExchange -> chain.filter(mutatedExchange));
    }

    private Mono<Void> processCorrelationId(ServerWebExchange exchange, FilterChainFunction next) {
        String correlationId = exchange.getAttribute(CORRELATION_ID_ATTR);

        if (correlationId == null) {
            List<String> incomingHeaders = exchange.getRequest().getHeaders().get(CORRELATION_ID_HEADER);
            if (incomingHeaders != null && incomingHeaders.size() == 1 && isValidCorrelationId(incomingHeaders.get(0))) {
                correlationId = incomingHeaders.get(0).trim();
                log.debug("Correlation ID recibido y validado: {}", correlationId);
            } else {
                correlationId = UUID.randomUUID().toString();
                if (incomingHeaders != null && !incomingHeaders.isEmpty()) {
                    log.debug("Correlation ID entrante inválido o duplicado ({} valores); generado nuevo UUID: {}",
                            incomingHeaders.size(), correlationId);
                } else {
                    log.debug("Correlation ID generado: {}", correlationId);
                }
            }
            exchange.getAttributes().put(CORRELATION_ID_ATTR, correlationId);
        }

        final String finalCorrelationId = correlationId;

        // Sustituir de forma idempotente para evitar duplicación de X-Correlation-Id aguas abajo
        ServerHttpRequest mutatedRequest = exchange.getRequest().mutate()
                .headers(headers -> headers.set(CORRELATION_ID_HEADER, finalCorrelationId))
                .build();

        ServerWebExchange mutatedExchange = exchange.mutate()
                .request(mutatedRequest)
                .build();

        // Garantizar un único encabezado X-Correlation-Id en la respuesta HTTP retornada al cliente
        mutatedExchange.getResponse().beforeCommit(() -> {
            mutatedExchange.getResponse().getHeaders().set(CORRELATION_ID_HEADER, finalCorrelationId);
            return Mono.empty();
        });

        mutatedExchange.getResponse().getHeaders().set(CORRELATION_ID_HEADER, finalCorrelationId);

        return next.apply(mutatedExchange);
    }

    @FunctionalInterface
    private interface FilterChainFunction {
        Mono<Void> apply(ServerWebExchange exchange);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
