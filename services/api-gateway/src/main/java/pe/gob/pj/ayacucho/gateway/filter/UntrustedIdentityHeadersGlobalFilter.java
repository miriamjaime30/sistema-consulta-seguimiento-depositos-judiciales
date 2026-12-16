package pe.gob.pj.ayacucho.gateway.filter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * GlobalFilter perimetral de defensa en profundidad contra suplantación de identidad por encabezados (header spoofing).
 *
 * <p>Elimina explícitamente encabezados entrantes no confiables suministrados por el cliente antes de enrutar
 * hacia los microservicios internos, garantizando que la identidad y autorización deriven exclusivamente
 * del token JWT RS256 validado y propagado en {@code Authorization: Bearer <JWT>}.</p>
 *
 * <p>Nombres y prefijos eliminados explícitamente:</p>
 * <ul>
 *   <li>Prefijo {@code X-User-*} (y encabezado {@code X-User})</li>
 *   <li>{@code X-Roles}</li>
 *   <li>{@code X-Authorities}</li>
 *   <li>{@code X-Forwarded-User}</li>
 *   <li>{@code X-Diagnostic-Key}</li>
 * </ul>
 *
 * <p>Preserva encabezados legítimos necesarios para HTTP, correlación ({@code X-Correlation-Id}),
 * autenticación ({@code Authorization}), trazabilidad distribuida y reenvío proxy estándar.</p>
 */
@Component
public class UntrustedIdentityHeadersGlobalFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(UntrustedIdentityHeadersGlobalFilter.class);

    public static final int FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 10;

    private static final String UNTRUSTED_USER_PREFIX = "x-user-";

    private static final Set<String> UNTRUSTED_EXACT_HEADERS = Set.of(
            "x-user",
            "x-roles",
            "x-authorities",
            "x-forwarded-user",
            "x-diagnostic-key"
    );

    public static boolean isUntrustedHeader(String headerName) {
        if (headerName == null || headerName.isBlank()) {
            return false;
        }
        String normalized = headerName.trim().toLowerCase(Locale.ROOT);
        return normalized.startsWith(UNTRUSTED_USER_PREFIX)
                || UNTRUSTED_EXACT_HEADERS.contains(normalized);
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        boolean hasUntrusted = exchange.getRequest().getHeaders().headerNames().stream()
                .anyMatch(UntrustedIdentityHeadersGlobalFilter::isUntrustedHeader);

        if (!hasUntrusted) {
            return chain.filter(exchange);
        }

        List<String> removedForLog = exchange.getRequest().getHeaders().headerNames().stream()
                .filter(UntrustedIdentityHeadersGlobalFilter::isUntrustedHeader)
                .toList();

        if (log.isWarnEnabled()) {
            log.warn("Eliminados {} encabezado(s) no confiables en ruta {}: {}",
                    removedForLog.size(),
                    exchange.getRequest().getPath().value(),
                    removedForLog);
        }

        ServerHttpRequest sanitizedRequest = exchange.getRequest().mutate()
                .headers(headers -> {
                    List<String> keysToRemove = headers.headerNames().stream()
                            .filter(UntrustedIdentityHeadersGlobalFilter::isUntrustedHeader)
                            .toList();
                    keysToRemove.forEach(headers::remove);
                })
                .build();

        return chain.filter(exchange.mutate().request(sanitizedRequest).build());
    }

    @Override
    public int getOrder() {
        return FILTER_ORDER;
    }
}
