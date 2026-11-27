package pe.gob.pj.ayacucho.judicial.beneficiary.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import pe.gob.pj.ayacucho.judicial.shared.exception.IdentityServiceUnavailableException;
import pe.gob.pj.ayacucho.judicial.shared.exception.UsuarioDestinoInvalidoException;

import java.time.Duration;
import java.util.UUID;

/**
 * Cliente HTTP síncrono sobre {@link RestClient} con timeouts cortos y comportamiento fail-closed
 * para consultar la elegibilidad de usuarios en {@code identity-service}.
 */
@Component
public class RestClientIdentityUserClient implements IdentityUserClient {

    private static final Logger log = LoggerFactory.getLogger(RestClientIdentityUserClient.class);

    private final RestClient restClient;

    @Autowired
    public RestClientIdentityUserClient(
            RestClient.Builder builder,
            @Value("${app.identity.base-url:http://identity-service:8081}") String baseUrl,
            @Value("${app.identity.connect-timeout-ms:1500}") int connectTimeoutMs,
            @Value("${app.identity.read-timeout-ms:2000}") int readTimeoutMs) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(connectTimeoutMs));
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        this.restClient = builder
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    public RestClientIdentityUserClient(RestClient restClient) {
        this.restClient = restClient;
    }

    @Override
    public BeneficiaryEligibilityDto getBeneficiaryEligibility(UUID idUsuario, String bearerToken, String correlationId) {
        if (bearerToken == null || bearerToken.isBlank()) {
            throw new IdentityServiceUnavailableException(
                    "No se encontró token Bearer para validar la cuenta destino en Identity Service.");
        }

        String resolvedCorrelationId = (correlationId != null && !correlationId.isBlank())
                ? correlationId
                : MDC.get("correlationId");

        try {
            RestClient.RequestHeadersSpec<?> spec = restClient.get()
                    .uri("/api/v1/users/{id}/beneficiary-eligibility", idUsuario)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken.trim())
                    .accept(MediaType.APPLICATION_JSON);

            if (resolvedCorrelationId != null && !resolvedCorrelationId.isBlank()) {
                spec = spec.header("X-Correlation-Id", resolvedCorrelationId);
            }

            return spec.exchange((req, res) -> {
                HttpStatusCode status = res.getStatusCode();
                if (status.value() == 404) {
                    throw new UsuarioDestinoInvalidoException(
                            "La cuenta de usuario indicada no existe en Identity Service.");
                }
                if (status.is2xxSuccessful()) {
                    BeneficiaryEligibilityDto dto = res.bodyTo(BeneficiaryEligibilityDto.class);
                    if (dto == null || dto.idUsuario() == null || !idUsuario.equals(dto.idUsuario())) {
                        throw new IdentityServiceUnavailableException(
                                "Respuesta inválida de Identity Service al validar elegibilidad del usuario.");
                    }
                    return dto;
                }
                log.warn("Identity Service respondió estado inesperado HTTP {} al consultar elegibilidad de idUsuario={}",
                        status.value(), idUsuario);
                throw new IdentityServiceUnavailableException(
                        "No fue posible validar la elegibilidad del usuario en Identity Service (HTTP " + status.value() + ").");
            });
        } catch (UsuarioDestinoInvalidoException | IdentityServiceUnavailableException ex) {
            throw ex;
        } catch (RestClientException ex) {
            log.warn("Fallo de comunicación con Identity Service al consultar elegibilidad de idUsuario={}: {}",
                    idUsuario, ex.getClass().getSimpleName());
            throw new IdentityServiceUnavailableException(
                    "Identity Service no está disponible para validar la cuenta destino.", ex);
        }
    }
}
