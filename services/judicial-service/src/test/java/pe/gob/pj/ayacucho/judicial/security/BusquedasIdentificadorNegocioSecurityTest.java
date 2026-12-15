package pe.gob.pj.ayacucho.judicial.security;

import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import pe.gob.pj.ayacucho.judicial.beneficiary.controller.BeneficiarioController;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.BeneficiarioBusquedaResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.BeneficiarioResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.BeneficiarioService;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.BeneficiarioVinculacionService;
import pe.gob.pj.ayacucho.judicial.config.WebSecurityConfig;
import pe.gob.pj.ayacucho.judicial.deposit.controller.DepositoController;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.dto.DepositoResponse;
import pe.gob.pj.ayacucho.judicial.deposit.service.DepositoService;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.DepositoNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.GlobalExceptionHandler;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        DepositoController.class,
        BeneficiarioController.class
})
@Import({
        WebSecurityConfig.class,
        JwtAuthenticationFilter.class,
        JudicialAuthenticationEntryPoint.class,
        JudicialAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@DisplayName("TASK-88A — @WebMvcTest Seguridad y Contratos de Búsquedas por Negocio")
class BusquedasIdentificadorNegocioSecurityTest {

    private static final String TOKEN_JUDICIAL = "token.judicial.88a";
    private static final String TOKEN_VALIDADOR = "token.validador.88a";
    private static final String TOKEN_ADMIN = "token.admin.88a";
    private static final String TOKEN_BENEFICIARIO = "token.beneficiario.88a";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private JwtTokenValidator tokenValidator;

    @MockBean
    private DepositoService depositoService;

    @MockBean
    private BeneficiarioService beneficiarioService;

    @MockBean
    private BeneficiarioVinculacionService beneficiarioVinculacionService;

    private void stubToken(String token, String username, List<String> roles, List<String> authorities) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(UUID.randomUUID().toString())
                .claim("username", username)
                .claim("roles", roles)
                .claim("authorities", authorities)
                .expirationTime(new Date(System.currentTimeMillis() + 300_000))
                .build();
        when(tokenValidator.parseAndValidateClaims(token)).thenReturn(claims);
    }

    @Test
    @DisplayName("GET /api/v1/depositos/buscar: 200 con DEPOSITO_REGISTRAR y DEPOSITO_VALIDAR, compatible con GET /{id}")
    void buscarDepositoPorNumeroExitosoYCompatibilidad() throws Exception {
        stubToken(TOKEN_JUDICIAL, "demo_judicial", List.of("PERSONAL_JUDICIAL"), List.of("DEPOSITO_REGISTRAR"));
        stubToken(TOKEN_VALIDADOR, "demo_validador", List.of("PERSONAL_VALIDADOR"), List.of("DEPOSITO_VALIDAR"));

        DepositoResponse dep = new DepositoResponse(
                5L, 2L, 7L, "DEP-2026-0005", "BANCO NACION", "PEN",
                new BigDecimal("1000.00"), EstadoDeposito.PENDIENTE_PROVEIDO,
                Instant.parse("2026-12-01T10:00:00Z"), 0L, Instant.now(), Instant.now()
        );
        when(depositoService.buscarPorNumero("DEP-2026-0005")).thenReturn(dep);
        when(depositoService.buscarPorId(5L)).thenReturn(dep);

        mockMvc.perform(get("/api/v1/depositos/buscar")
                        .param("numero", "DEP-2026-0005")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idDeposito").value(5))
                .andExpect(jsonPath("$.numeroDeposito").value("DEP-2026-0005"));

        mockMvc.perform(get("/api/v1/depositos/buscar")
                        .param("numero", "DEP-2026-0005")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idDeposito").value(5));

        mockMvc.perform(get("/api/v1/depositos/5")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idDeposito").value(5));
    }

    @Test
    @DisplayName("GET /api/v1/depositos/buscar: 404 si no existe, 400 si parámetro vacío o inválido, 401 anónimo, 403 sin permiso")
    void buscarDepositoPorNumeroErroresYSeguridad() throws Exception {
        stubToken(TOKEN_JUDICIAL, "demo_judicial", List.of("PERSONAL_JUDICIAL"), List.of("DEPOSITO_REGISTRAR"));
        stubToken(TOKEN_ADMIN, "admin", List.of("ADMINISTRADOR"), List.of("AUDITORIA_CONSULTAR"));
        stubToken(TOKEN_BENEFICIARIO, "demo_beneficiario", List.of("BENEFICIARIO"), List.of("BENEFICIARIO_DEPOSITO_CONSULTAR"));

        when(depositoService.buscarPorNumero("DEP-INEXISTENTE"))
                .thenThrow(new DepositoNotFoundException("DEP-INEXISTENTE"));

        // 404
        mockMvc.perform(get("/api/v1/depositos/buscar")
                        .param("numero", "DEP-INEXISTENTE")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isNotFound());

        // 400 parámetro ausente, vacío o formato inválido (OBS-02)
        mockMvc.perform(get("/api/v1/depositos/buscar")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/depositos/buscar")
                        .param("numero", "   ")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/depositos/buscar")
                        .param("numero", "DEP/INVALIDO*?")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isBadRequest());

        // A partir de aquí ninguna petición debe llegar al servicio: la seguridad corta antes del controlador.
        clearInvocations(depositoService);

        // 401 anónimo
        mockMvc.perform(get("/api/v1/depositos/buscar").param("numero", "DEP-2026-0005"))
                .andExpect(status().isUnauthorized());

        // 403 ADMINISTRADOR y BENEFICIARIO
        mockMvc.perform(get("/api/v1/depositos/buscar")
                        .param("numero", "DEP-2026-0005")
                        .header("Authorization", "Bearer " + TOKEN_ADMIN))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/depositos/buscar")
                        .param("numero", "DEP-2026-0005")
                        .header("Authorization", "Bearer " + TOKEN_BENEFICIARIO))
                .andExpect(status().isForbidden());

        verifyNoInteractions(depositoService);
    }

    @Test
    @DisplayName("POST /api/v1/beneficiarios/buscar: 200 sin PII adicional, compatible con GET /{id}")
    void buscarBeneficiarioPorDniExitosoSinPiiExtra() throws Exception {
        stubToken(TOKEN_JUDICIAL, "demo_judicial", List.of("PERSONAL_JUDICIAL"), List.of("DEPOSITO_REGISTRAR"));
        stubToken(TOKEN_VALIDADOR, "demo_validador", List.of("PERSONAL_VALIDADOR"), List.of("DEPOSITO_VALIDAR"));

        BeneficiarioBusquedaResponse resp = new BeneficiarioBusquedaResponse(
                12L, "90000012", "Maria", "Quispe"
        );
        when(beneficiarioService.buscarPorDni("90000012")).thenReturn(resp);
        when(beneficiarioService.buscarPorId(12L)).thenReturn(
                new BeneficiarioResponse(12L, null, "90000012", "Maria", "Quispe", null, null, null, Instant.now())
        );

        mockMvc.perform(post("/api/v1/beneficiarios/buscar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dni\":\"90000012\"}")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idBeneficiario").value(12))
                .andExpect(jsonPath("$.nombres").value("Maria"))
                .andExpect(jsonPath("$.telefono").doesNotExist())
                .andExpect(jsonPath("$.correo").doesNotExist())
                .andExpect(jsonPath("$.direccion").doesNotExist())
                .andExpect(jsonPath("$.idUsuario").doesNotExist())
                .andExpect(jsonPath("$.tipoIdentidad").doesNotExist());

        mockMvc.perform(post("/api/v1/beneficiarios/buscar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dni\":\"90000012\"}")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idBeneficiario").value(12));

        mockMvc.perform(get("/api/v1/beneficiarios/12")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idBeneficiario").value(12));
    }

    @Test
    @DisplayName("POST /api/v1/beneficiarios/buscar: 404 sin fuga DNI, 400 formato inválido, 401 anónimo, 403 sin permiso")
    void buscarBeneficiarioPorDniErroresYSeguridad() throws Exception {
        stubToken(TOKEN_JUDICIAL, "demo_judicial", List.of("PERSONAL_JUDICIAL"), List.of("DEPOSITO_REGISTRAR"));
        stubToken(TOKEN_ADMIN, "admin", List.of("ADMINISTRADOR"), List.of("AUDITORIA_CONSULTAR"));
        stubToken(TOKEN_BENEFICIARIO, "demo_beneficiario", List.of("BENEFICIARIO"), List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR"));

        String dniInexistente = "90000099";
        when(beneficiarioService.buscarPorDni(dniInexistente))
                .thenThrow(new BeneficiarioNotFoundException("DNI", dniInexistente));

        // 404 sin exponer DNI en el cuerpo de respuesta
        MvcResult notFoundRes = mockMvc.perform(post("/api/v1/beneficiarios/buscar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dni\":\"" + dniInexistente + "\"}")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isNotFound())
                .andReturn();
        assertThat(notFoundRes.getResponse().getContentAsString()).doesNotContain(dniInexistente);

        // 400 DNI vacío o no 8 dígitos
        mockMvc.perform(post("/api/v1/beneficiarios/buscar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dni\":\"\"}")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/beneficiarios/buscar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dni\":\"1234\"}")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/beneficiarios/buscar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dni\":\"ABCD1234\"}")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isBadRequest());

        // 401 anónimo
        mockMvc.perform(post("/api/v1/beneficiarios/buscar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dni\":\"90000012\"}"))
                .andExpect(status().isUnauthorized());

        // 403 ADMINISTRADOR y BENEFICIARIO
        mockMvc.perform(post("/api/v1/beneficiarios/buscar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dni\":\"90000012\"}")
                        .header("Authorization", "Bearer " + TOKEN_ADMIN))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/beneficiarios/buscar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dni\":\"90000012\"}")
                        .header("Authorization", "Bearer " + TOKEN_BENEFICIARIO))
                .andExpect(status().isForbidden());

        verifyNoInteractions(beneficiarioVinculacionService);
    }
}
