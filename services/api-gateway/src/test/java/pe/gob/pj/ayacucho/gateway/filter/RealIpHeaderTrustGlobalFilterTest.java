package pe.gob.pj.ayacucho.gateway.filter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("RealIpHeaderTrustGlobalFilter: X-Real-IP solo desde el proxy de borde (A2)")
class RealIpHeaderTrustGlobalFilterTest {

    private static final String CADDY = "172.30.10.2";
    private static final String CLIENT_IP = "198.51.100.20";

    private static HttpHeaders forward(RealIpHeaderTrustGlobalFilter filter, String peer, String... realIp) throws Exception {
        MockServerHttpRequest.BaseBuilder<?> builder = MockServerHttpRequest.post("/api/v1/auth/login")
                .header(HttpHeaders.AUTHORIZATION, "Bearer t")
                .header("X-Correlation-Id", "c-1");
        if (realIp.length > 0) {
            builder.header(RealIpHeaderTrustGlobalFilter.REAL_IP_HEADER, realIp);
        }
        if (peer != null) {
            builder.remoteAddress(new InetSocketAddress(InetAddress.getByName(peer), 40000));
        }
        MockServerWebExchange exchange = MockServerWebExchange.from(builder.build());
        AtomicReference<ServerWebExchange> captured = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            captured.set(ex);
            return Mono.empty();
        };
        filter.filter(exchange, chain).block();
        assertThat(captured.get()).as("la petición continúa por la cadena").isNotNull();
        return captured.get().getRequest().getHeaders();
    }

    @Test
    @DisplayName("Desde Caddy, X-Real-IP se conserva intacta")
    void keepsRealIpFromTrustedPeer() throws Exception {
        HttpHeaders out = forward(new RealIpHeaderTrustGlobalFilter(CADDY), CADDY, CLIENT_IP);
        assertThat(out.get(RealIpHeaderTrustGlobalFilter.REAL_IP_HEADER)).containsExactly(CLIENT_IP);
        assertThat(out.getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer t");
    }

    @ParameterizedTest(name = "par no confiable {0}")
    @ValueSource(strings = {"172.30.10.5", "172.30.20.9", "172.30.10.1", "127.0.0.1", "172.30.10.3"})
    @DisplayName("Desde cualquier otro par (frontend, backends, host, el propio gateway) se elimina")
    void stripsRealIpFromUntrustedPeers(String peer) throws Exception {
        HttpHeaders out = forward(new RealIpHeaderTrustGlobalFilter(CADDY), peer, "203.0.113.9");
        assertThat(out.containsHeader(RealIpHeaderTrustGlobalFilter.REAL_IP_HEADER)).isFalse();
        assertThat(out.getFirst("X-Correlation-Id")).as("el resto de cabeceras se conserva").isEqualTo("c-1");
    }

    @Test
    @DisplayName("Varias X-Real-IP desde un par no confiable: se eliminan todas")
    void stripsAllValuesFromUntrustedPeer() throws Exception {
        HttpHeaders out = forward(new RealIpHeaderTrustGlobalFilter(CADDY), "172.30.10.5", "203.0.113.9", CLIENT_IP);
        assertThat(out.containsHeader(RealIpHeaderTrustGlobalFilter.REAL_IP_HEADER)).isFalse();
    }

    @Test
    @DisplayName("Sin dirección remota conocida se elimina")
    void stripsWhenRemoteAddressUnknown() throws Exception {
        HttpHeaders out = forward(new RealIpHeaderTrustGlobalFilter(CADDY), null, CLIENT_IP);
        assertThat(out.containsHeader(RealIpHeaderTrustGlobalFilter.REAL_IP_HEADER)).isFalse();
    }

    @Test
    @DisplayName("Sin configuración (valor por defecto) se elimina siempre, también desde Caddy")
    void stripsAlwaysWhenNotConfigured() throws Exception {
        HttpHeaders out = forward(new RealIpHeaderTrustGlobalFilter(""), CADDY, CLIENT_IP);
        assertThat(out.containsHeader(RealIpHeaderTrustGlobalFilter.REAL_IP_HEADER)).isFalse();
    }

    @Test
    @DisplayName("Un par IPv4 visto como IPv4 mapeada en IPv6 se reconoce")
    void recognisesIpv4MappedPeer() throws Exception {
        RealIpHeaderTrustGlobalFilter filter = new RealIpHeaderTrustGlobalFilter(CADDY);
        byte[] mapped = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xff, (byte) 0xff, (byte) 172, 30, 10, 2};
        InetSocketAddress peer = new InetSocketAddress(java.net.Inet6Address.getByAddress(null, mapped, -1), 1);
        assertThat(filter.isTrustedPeer(peer)).isTrue();
        assertThat(filter.isTrustedPeer(new InetSocketAddress(InetAddress.getByName("172.30.10.5"), 1))).isFalse();
    }

    @Test
    @DisplayName("Sin X-Real-IP la petición no se modifica")
    void passesThroughWithoutHeader() throws Exception {
        HttpHeaders out = forward(new RealIpHeaderTrustGlobalFilter(CADDY), "172.30.10.5");
        assertThat(out.containsHeader(RealIpHeaderTrustGlobalFilter.REAL_IP_HEADER)).isFalse();
        assertThat(out.getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer t");
    }

    @ParameterizedTest(name = "entrada inválida \"{0}\"")
    @ValueSource(strings = {"caddy", "172.30.10.0/29", "172.30.10.*", "256.1.1.1", "localhost", "172.30.10.2 x"})
    @DisplayName("Solo admite IP literales: rangos, comodines o nombres impiden el arranque")
    void rejectsNonLiteralConfiguration(String entry) {
        assertThatThrownBy(() -> new RealIpHeaderTrustGlobalFilter(entry))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("trusted-proxies");
    }

    @Test
    @DisplayName("Admite varias IP separadas por comas, IPv4 e IPv6")
    void parsesListOfLiterals() throws Exception {
        assertThat(RealIpHeaderTrustGlobalFilter.parse(" 172.30.10.2 , ::1 ,"))
                .containsExactlyInAnyOrder(InetAddress.getByName("172.30.10.2"), InetAddress.getByName("::1"));
    }

    @Test
    @DisplayName("Se ejecuta antes que los demás filtros propios")
    void runsBeforeOtherFilters() {
        assertThat(RealIpHeaderTrustGlobalFilter.FILTER_ORDER)
                .isLessThan(UntrustedIdentityHeadersGlobalFilter.FILTER_ORDER)
                .isGreaterThan(Ordered.HIGHEST_PRECEDENCE);
    }
}
