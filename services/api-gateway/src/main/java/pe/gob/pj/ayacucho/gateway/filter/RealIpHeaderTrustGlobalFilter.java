package pe.gob.pj.ayacucho.gateway.filter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Acepta {@code X-Real-IP} solo cuando el par TCP es el proxy de borde (Caddy).
 *
 * <p>Caddy sustituye siempre {@code X-Real-IP} por la IP del cliente y identity-service la usa como IP original
 * ({@code RemoteIpValve}, confiando solo en la IP del gateway). Sin este filtro, cualquier otro par que alcance el
 * gateway (otro contenedor de la red {@code frontdoor} o {@code app}, o el host) podría fijar una IP arbitraria
 * en la auditoría y en los límites por IP de identity.</p>
 *
 * <p>Configuración: {@code app.security.real-ip.trusted-proxies} (en Compose,
 * {@code APP_SECURITY_REALIP_TRUSTEDPROXIES}), lista separada por comas de IP literales exactas, sin rangos ni
 * nombres DNS. Vacía (valor por defecto): {@code X-Real-IP} se elimina siempre. Una entrada que no sea una IP
 * literal impide el arranque.</p>
 */
@Component
public class RealIpHeaderTrustGlobalFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RealIpHeaderTrustGlobalFilter.class);

    public static final String REAL_IP_HEADER = "X-Real-IP";

    /** Antes que cualquier otro filtro propio y que el enrutado. */
    public static final int FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 5;

    private static final Pattern IPV4_LITERAL = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
    private static final Pattern IPV6_LITERAL = Pattern.compile("^[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*$");

    private final Set<InetAddress> trustedProxies;

    public RealIpHeaderTrustGlobalFilter(@Value("${app.security.real-ip.trusted-proxies:}") String trustedProxies) {
        this.trustedProxies = parse(trustedProxies);
        log.info("X-Real-IP solo se acepta de: {}", this.trustedProxies.isEmpty() ? "(ningún par; siempre se elimina)"
                : this.trustedProxies.stream().map(InetAddress::getHostAddress).sorted().toList());
    }

    static Set<InetAddress> parse(String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(entry -> !entry.isEmpty())
                .map(RealIpHeaderTrustGlobalFilter::literal)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Convierte una IP literal sin consultar DNS; cualquier otra cosa es un error de configuración. */
    private static InetAddress literal(String entry) {
        var v4 = IPV4_LITERAL.matcher(entry);
        boolean valid = v4.matches()
                ? java.util.stream.IntStream.rangeClosed(1, 4).allMatch(i -> Integer.parseInt(v4.group(i)) <= 255)
                : IPV6_LITERAL.matcher(entry).matches();
        if (!valid) {
            throw new IllegalStateException(
                    "app.security.real-ip.trusted-proxies solo admite IP literales (sin rangos ni nombres): " + entry);
        }
        try {
            return InetAddress.getByName(entry); // literal: no hay resolución DNS
        } catch (UnknownHostException e) {
            throw new IllegalStateException("app.security.real-ip.trusted-proxies: IP no válida: " + entry, e);
        }
    }

    boolean isTrustedPeer(InetSocketAddress remote) {
        if (remote == null || remote.getAddress() == null) {
            return false;
        }
        InetAddress peer = remote.getAddress();
        if (trustedProxies.contains(peer)) {
            return true;
        }
        // Par IPv4 visto como IPv4 mapeada en IPv6 (::ffff:a.b.c.d).
        byte[] raw = peer.getAddress();
        if (raw.length == 16 && isIpv4Mapped(raw)) {
            try {
                return trustedProxies.contains(InetAddress.getByAddress(Arrays.copyOfRange(raw, 12, 16)));
            } catch (UnknownHostException e) {
                return false;
            }
        }
        return false;
    }

    private static boolean isIpv4Mapped(byte[] raw) {
        for (int i = 0; i < 10; i++) {
            if (raw[i] != 0) {
                return false;
            }
        }
        return raw[10] == (byte) 0xff && raw[11] == (byte) 0xff;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        if (!request.getHeaders().containsHeader(REAL_IP_HEADER) || isTrustedPeer(request.getRemoteAddress())) {
            return chain.filter(exchange);
        }
        if (log.isWarnEnabled()) {
            InetSocketAddress remote = request.getRemoteAddress();
            log.warn("Eliminada la cabecera {} recibida de un par no confiable {} en la ruta {}",
                    REAL_IP_HEADER,
                    remote == null || remote.getAddress() == null ? "(desconocido)" : remote.getAddress().getHostAddress(),
                    request.getPath().value());
        }
        ServerHttpRequest sanitized = request.mutate().headers(headers -> headers.remove(REAL_IP_HEADER)).build();
        return chain.filter(exchange.mutate().request(sanitized).build());
    }

    @Override
    public int getOrder() {
        return FILTER_ORDER;
    }
}
