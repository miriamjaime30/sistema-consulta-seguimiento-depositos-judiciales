package pe.gob.pj.ayacucho.gateway.filter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayFiltersUnitTest {

    private static final Pattern UUID_PATTERN =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private final UntrustedIdentityHeadersGlobalFilter headerFilter = new UntrustedIdentityHeadersGlobalFilter();
    private final CorrelationIdGlobalFilter correlationFilter = new CorrelationIdGlobalFilter();

    @Test
    @DisplayName("Elimina todos los encabezados de identidad no confiables preservando encabezados legítimos HTTP/tracing")
    void stripsUntrustedIdentityHeadersWhilePreservingLegitimateHeaders() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/expedientes/10")
                .header(HttpHeaders.AUTHORIZATION, "Bearer valid-token")
                .header(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, "trace-valid-001")
                .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
                .header("X-B3-TraceId", "4bf92f3577b34da6")
                .header("X-Forwarded-For", "190.10.20.30")
                .header("X-User-Id", "00000000-0000-0000-0000-000000000999")
                .header("x-user-username", "spoofed.admin")
                .header("X-User-Roles", "ADMINISTRADOR")
                .header("X-User", "spoofed")
                .header("X-Roles", "ADMINISTRADOR", "PERSONAL_VALIDADOR")
                .header("x-authorities", "DEPOSITO_VALIDAR", "USUARIO_CREAR")
                .header("X-Forwarded-User", "forged.user")
                .header("X-Diagnostic-Key", "forged-secret-key")
                .build();

        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        AtomicReference<ServerWebExchange> captured = new AtomicReference<>();

        GatewayFilterChain chain = ex -> {
            captured.set(ex);
            return Mono.empty();
        };

        headerFilter.filter(exchange, chain).block();

        assertThat(captured.get()).isNotNull();
        HttpHeaders out = captured.get().getRequest().getHeaders();

        assertThat(out.containsHeader("X-User-Id")).isFalse();
        assertThat(out.containsHeader("x-user-username")).isFalse();
        assertThat(out.containsHeader("X-User-Roles")).isFalse();
        assertThat(out.containsHeader("X-User")).isFalse();
        assertThat(out.containsHeader("X-Roles")).isFalse();
        assertThat(out.containsHeader("x-authorities")).isFalse();
        assertThat(out.containsHeader("X-Forwarded-User")).isFalse();
        assertThat(out.containsHeader("X-Diagnostic-Key")).isFalse();

        assertThat(out.getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer valid-token");
        assertThat(out.getFirst(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)).isEqualTo("trace-valid-001");
        assertThat(out.getFirst("traceparent")).isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        assertThat(out.getFirst("X-B3-TraceId")).isEqualTo("4bf92f3577b34da6");
        assertThat(out.getFirst("X-Forwarded-For")).isEqualTo("190.10.20.30");
    }

    @Test
    @DisplayName("CorrelationIdGlobalFilter no duplica al encadenar WebFilter + GlobalFilter y reemplaza IDs malformados/duplicados")
    void correlationIdReplacesWithoutDuplicating() {
        // Caso 1: Header válido ejecutado secuencialmente como WebFilter y luego GlobalFilter
        MockServerHttpRequest validReq = MockServerHttpRequest.get("/api/v1/expedientes")
                .header(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, "  trace-ayacucho-2026  ")
                .build();
        MockServerWebExchange validExchange = MockServerWebExchange.from(validReq);
        AtomicReference<ServerWebExchange> afterBothFilters = new AtomicReference<>();

        WebFilterChain webChain = ex -> correlationFilter.filter(ex, (GatewayFilterChain) mutated -> {
            afterBothFilters.set(mutated);
            return Mono.empty();
        });
        correlationFilter.filter(validExchange, webChain).block();

        List<String> validPropagated = afterBothFilters.get().getRequest().getHeaders()
                .get(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER);
        assertThat(validPropagated).containsExactly("trace-ayacucho-2026");
        assertThat(afterBothFilters.get().getResponse().getHeaders()
                .get(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)).containsExactly("trace-ayacucho-2026");

        // Caso 2: Header malformado es sustituido por un único UUID
        MockServerHttpRequest badReq = MockServerHttpRequest.get("/api/v1/expedientes")
                .header(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, "<bad!>")
                .build();
        MockServerWebExchange badExchange = MockServerWebExchange.from(badReq);
        AtomicReference<ServerWebExchange> afterBad = new AtomicReference<>();
        correlationFilter.filter(badExchange, (WebFilterChain) ex -> correlationFilter.filter(ex, (GatewayFilterChain) m -> {
            afterBad.set(m);
            return Mono.empty();
        })).block();

        List<String> badPropagated = afterBad.get().getRequest().getHeaders()
                .get(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER);
        assertThat(badPropagated).hasSize(1);
        assertThat(UUID_PATTERN.matcher(badPropagated.get(0)).matches()).isTrue();
        assertThat(badPropagated.get(0)).doesNotContain("bad");

        // Caso 3: Dos headers entrantes duplicados se consolidan a un único UUID generado
        MockServerHttpRequest dupReq = MockServerHttpRequest.get("/api/v1/expedientes")
                .header(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, "trace-valid-11111111", "trace-valid-22222222")
                .build();
        MockServerWebExchange dupExchange = MockServerWebExchange.from(dupReq);
        AtomicReference<ServerWebExchange> afterDup = new AtomicReference<>();
        correlationFilter.filter(dupExchange, (WebFilterChain) ex -> correlationFilter.filter(ex, (GatewayFilterChain) m -> {
            afterDup.set(m);
            return Mono.empty();
        })).block();

        List<String> dupPropagated = afterDup.get().getRequest().getHeaders()
                .get(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER);
        assertThat(dupPropagated).hasSize(1);
        assertThat(UUID_PATTERN.matcher(dupPropagated.get(0)).matches()).isTrue();
        assertThat(afterDup.get().getResponse().getHeaders()
                .get(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)).containsExactly(dupPropagated.get(0));
    }
}
