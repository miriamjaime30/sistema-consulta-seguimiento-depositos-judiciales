package pe.gob.pj.ayacucho.judicial.beneficiary.client;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import pe.gob.pj.ayacucho.judicial.shared.exception.IdentityServiceUnavailableException;
import pe.gob.pj.ayacucho.judicial.shared.exception.UsuarioDestinoInvalidoException;

import java.net.SocketTimeoutException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("RestClientIdentityUserClient — Pruebas Unitarias Fail-Closed y Contratos HTTP")
class RestClientIdentityUserClientTest {

    private static final String BASE_URL = "http://identity-service:8081";

    @Test
    @DisplayName("GET 200 OK propaga Bearer y X-Correlation-Id y deserializa los 4 campos de elegibilidad")
    void getBeneficiaryEligibility_ok_deserializaYPropagaHeaders() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClientIdentityUserClient client = new RestClientIdentityUserClient(builder.build());

        UUID userId = UUID.randomUUID();
        String json = """
                {
                  "idUsuario": "%s",
                  "activo": true,
                  "tieneRolBeneficiario": true,
                  "soloRolBeneficiario": true
                }
                """.formatted(userId);

        server.expect(requestTo(BASE_URL + "/api/v1/users/" + userId + "/beneficiary-eligibility"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer jwt-operador"))
                .andExpect(header("X-Correlation-Id", "corr-123"))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

        BeneficiaryEligibilityDto dto = client.getBeneficiaryEligibility(userId, "jwt-operador", "corr-123");

        assertThat(dto.idUsuario()).isEqualTo(userId);
        assertThat(dto.activo()).isTrue();
        assertThat(dto.tieneRolBeneficiario()).isTrue();
        assertThat(dto.soloRolBeneficiario()).isTrue();
        server.verify();
    }

    @Test
    @DisplayName("HTTP 404 en Identity Service lanza UsuarioDestinoInvalidoException (422)")
    void getBeneficiaryEligibility_404_lanzaUsuarioDestinoInvalido() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClientIdentityUserClient client = new RestClientIdentityUserClient(builder.build());

        UUID userId = UUID.randomUUID();
        server.expect(requestTo(BASE_URL + "/api/v1/users/" + userId + "/beneficiary-eligibility"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> client.getBeneficiaryEligibility(userId, "jwt-operador", "corr-1"))
                .isInstanceOf(UsuarioDestinoInvalidoException.class);
        server.verify();
    }

    @Test
    @DisplayName("HTTP 401/403/5xx o timeout falla cerrado con IdentityServiceUnavailableException (503)")
    void getBeneficiaryEligibility_erroresYTimeout_failClosed503() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClientIdentityUserClient client = new RestClientIdentityUserClient(builder.build());

        UUID userId = UUID.randomUUID();
        server.expect(requestTo(BASE_URL + "/api/v1/users/" + userId + "/beneficiary-eligibility"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
        server.expect(requestTo(BASE_URL + "/api/v1/users/" + userId + "/beneficiary-eligibility"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        server.expect(requestTo(BASE_URL + "/api/v1/users/" + userId + "/beneficiary-eligibility"))
                .andRespond(withException(new SocketTimeoutException("read timed out")));

        assertThatThrownBy(() -> client.getBeneficiaryEligibility(userId, "jwt-operador", "corr-1"))
                .isInstanceOf(IdentityServiceUnavailableException.class);
        assertThatThrownBy(() -> client.getBeneficiaryEligibility(userId, "jwt-operador", "corr-2"))
                .isInstanceOf(IdentityServiceUnavailableException.class);
        assertThatThrownBy(() -> client.getBeneficiaryEligibility(userId, "jwt-operador", "corr-3"))
                .isInstanceOf(IdentityServiceUnavailableException.class)
                .hasCauseInstanceOf(ResourceAccessException.class);
        server.verify();
    }

    @Test
    @DisplayName("Token Bearer ausente falla cerrado con IdentityServiceUnavailableException sin invocar HTTP")
    void getBeneficiaryEligibility_sinBearer_failClosed() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        RestClientIdentityUserClient client = new RestClientIdentityUserClient(builder.build());

        assertThatThrownBy(() -> client.getBeneficiaryEligibility(UUID.randomUUID(), "  ", "corr-1"))
                .isInstanceOf(IdentityServiceUnavailableException.class);
    }
}
