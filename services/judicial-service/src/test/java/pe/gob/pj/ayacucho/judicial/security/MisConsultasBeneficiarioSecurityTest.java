package pe.gob.pj.ayacucho.judicial.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import pe.gob.pj.ayacucho.judicial.beneficiary.controller.MisConsultasBeneficiarioController;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiDepositoDetalleResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiDepositoResumenResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiHistorialDepositoResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.PortalBeneficiarioConsultaService;
import pe.gob.pj.ayacucho.judicial.change_request.dto.PageResponse;
import pe.gob.pj.ayacucho.judicial.config.WebSecurityConfig;
import pe.gob.pj.ayacucho.judicial.deposit.controller.DepositoController;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.service.DepositoService;
import pe.gob.pj.ayacucho.judicial.expediente.controller.ExpedienteController;
import pe.gob.pj.ayacucho.judicial.expediente.service.ExpedienteService;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNoVinculadoException;
import pe.gob.pj.ayacucho.judicial.shared.exception.GlobalExceptionHandler;
import pe.gob.pj.ayacucho.judicial.shared.exception.InvalidQueryParameterException;
import pe.gob.pj.ayacucho.judicial.shared.exception.RecursoBeneficiarioNotFoundException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        MisConsultasBeneficiarioController.class,
        DepositoController.class,
        ExpedienteController.class
})
@Import({
        WebSecurityConfig.class,
        JwtAuthenticationFilter.class,
        JudicialAuthenticationEntryPoint.class,
        JudicialAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@DisplayName("Seguridad RBAC @WebMvcTest — Consulta Autónoma del Beneficiario")
class MisConsultasBeneficiarioSecurityTest {

    private static final String TOKEN_BENEFICIARIO_OK = "token.benef.ok";
    private static final String TOKEN_BENEFICIARIO_SIN_PERMISOS = "token.benef.sin.perm";
    private static final String TOKEN_SOLO_PERMISO_SIN_ROL = "token.solo.permiso";
    private static final String TOKEN_PERSONAL_JUDICIAL = "token.judicial";
    private static final String TOKEN_VALIDADOR = "token.validador";
    private static final String TOKEN_ADMIN = "token.admin";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private JwtTokenValidator tokenValidator;

    @MockBean
    private PortalBeneficiarioConsultaService consultaService;

    @MockBean
    private DepositoService depositoService;

    @MockBean
    private ExpedienteService expedienteService;

    private UUID stubToken(String token, String username, List<String> roles, List<String> authorities) {
        UUID userId = UUID.randomUUID();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(userId.toString())
                .claim("username", username)
                .claim("roles", roles)
                .claim("authorities", authorities)
                .build();
        when(tokenValidator.parseAndValidateClaims(token)).thenReturn(claims);
        return userId;
    }

    @Test
    @DisplayName("Todos los endpoints /api/v1/mis-* rechazan sin token con 401 Unauthorized")
    void misEndpoints_sinToken_retorna401() throws Exception {
        for (String uri : List.of(
                "/api/v1/mis-expedientes",
                "/api/v1/mis-expedientes/1",
                "/api/v1/mis-depositos",
                "/api/v1/mis-depositos/1",
                "/api/v1/mis-depositos/1/historial")) {
            mockMvc.perform(get(uri))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }
        verifyNoInteractions(consultaService);
    }

    @Test
    @DisplayName("Roles internos (PERSONAL_JUDICIAL, VALIDADOR, ADMIN), sin permisos o permiso sin rol BENEFICIARIO reciben 403")
    void misEndpoints_rolesNoAutorizados_retorna403() throws Exception {
        stubToken(TOKEN_PERSONAL_JUDICIAL, "jperez", List.of("PERSONAL_JUDICIAL"),
                List.of("DEPOSITO_REGISTRAR", "EXPEDIENTE_CONSULTAR", "BENEFICIARIO_VINCULAR_USUARIO"));
        stubToken(TOKEN_VALIDADOR, "mvalenzuela", List.of("PERSONAL_VALIDADOR"),
                List.of("DEPOSITO_VALIDAR", "EXPEDIENTE_CONSULTAR"));
        stubToken(TOKEN_ADMIN, "admin", List.of("ADMINISTRADOR"),
                List.of("USUARIO_CREAR", "USUARIO_MODIFICAR"));
        stubToken(TOKEN_BENEFICIARIO_SIN_PERMISOS, "benef_empty", List.of("BENEFICIARIO"), List.of());
        stubToken(TOKEN_SOLO_PERMISO_SIN_ROL, "hybrid_hack", List.of("PERSONAL_JUDICIAL"),
                List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR", "BENEFICIARIO_DEPOSITO_CONSULTAR"));

        for (String token : List.of(
                TOKEN_PERSONAL_JUDICIAL,
                TOKEN_VALIDADOR,
                TOKEN_ADMIN,
                TOKEN_BENEFICIARIO_SIN_PERMISOS,
                TOKEN_SOLO_PERMISO_SIN_ROL)) {
            for (String uri : List.of(
                    "/api/v1/mis-expedientes",
                    "/api/v1/mis-expedientes/10",
                    "/api/v1/mis-depositos",
                    "/api/v1/mis-depositos/10",
                    "/api/v1/mis-depositos/10/historial")) {
                mockMvc.perform(get(uri).header("Authorization", "Bearer " + token))
                        .andExpect(status().isForbidden())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
            }
        }
        verifyNoInteractions(consultaService);
    }

    @Test
    @DisplayName("BENEFICIARIO con permisos accede a /api/v1/mis-* ignorando idBeneficiario/dni cliente, pero recibe 403 en endpoints internos")
    void beneficiarioAutorizado_accedePortalYEsBloqueadoEnInternos() throws Exception {
        UUID userId = stubToken(TOKEN_BENEFICIARIO_OK, "benef_juan",
                List.of("BENEFICIARIO"),
                List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR", "BENEFICIARIO_DEPOSITO_CONSULTAR"));

        MiExpedienteResponse expResp = new MiExpedienteResponse(
                10L, "00100-2026-0-AYAC-JR-FA-01", 2026, "AYAC", "JR", "FA", "01",
                "EN_TRAMITE", "ALIMENTOS", "Dr. Soto", "Sec. Ruiz", "DEMANDANTE",
                Instant.now(), Instant.now(), null);
        when(consultaService.listarMisExpedientes(eq(userId), eq(0), eq(20), any()))
                .thenReturn(new PageResponse<>(List.of(expResp), 0, 20, 1, 1, true, true));
        when(consultaService.obtenerMiExpediente(userId, 10L)).thenReturn(expResp);

        MiDepositoResumenResponse depResumen = new MiDepositoResumenResponse(
                20L, 10L, "00100-2026-0-AYAC-JR-FA-01", "DEP-2026-01", "Consignante",
                "PEN", new BigDecimal("500.00"), EstadoDeposito.PENDIENTE_PROVEIDO,
                Instant.now(), Instant.now(), 5L, Instant.now(), Instant.now(), false, null);
        when(consultaService.listarMisDepositos(eq(userId), any(), any(), eq(0), eq(20), any()))
                .thenReturn(new PageResponse<>(List.of(depResumen), 0, 20, 1, 1, true, true));

        MiDepositoDetalleResponse depDetalle = new MiDepositoDetalleResponse(
                20L, 10L, "00100-2026-0-AYAC-JR-FA-01", "DEP-2026-01", "Consignante",
                "PEN", new BigDecimal("500.00"), EstadoDeposito.PENDIENTE_PROVEIDO,
                Instant.now(), Instant.now(), 5L, Instant.now(), Instant.now(), false, null,
                "1er Juzgado", "Sec. Ruiz", "Juan", "Pedro", "Alimentos");
        when(consultaService.obtenerMiDeposito(userId, 20L)).thenReturn(depDetalle);

        when(consultaService.listarMiHistorialDeposito(userId, 20L))
                .thenReturn(List.of(new MiHistorialDepositoResponse(1L, null, "PENDIENTE_PROVEIDO", Instant.now())));

        // Cliente intenta manipular query params idBeneficiario/dni -> ignorados, el servicio recibe exclusivamente userId del JWT sub
        mockMvc.perform(get("/api/v1/mis-expedientes?idBeneficiario=9999&dni=99999999")
                        .header("Authorization", "Bearer " + TOKEN_BENEFICIARIO_OK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].idExpediente").value(10));

        mockMvc.perform(get("/api/v1/mis-expedientes/10")
                        .header("Authorization", "Bearer " + TOKEN_BENEFICIARIO_OK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.numeroExpediente").value("00100-2026-0-AYAC-JR-FA-01"));

        mockMvc.perform(get("/api/v1/mis-depositos?idBeneficiario=9999")
                        .header("Authorization", "Bearer " + TOKEN_BENEFICIARIO_OK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].verificado").value(false))
                .andExpect(jsonPath("$.content[0].fechaUltimaVerificacion").doesNotExist());

        mockMvc.perform(get("/api/v1/mis-depositos/20")
                        .header("Authorization", "Bearer " + TOKEN_BENEFICIARIO_OK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organoJurisdiccional").value("1er Juzgado"));

        mockMvc.perform(get("/api/v1/mis-depositos/20/historial")
                        .header("Authorization", "Bearer " + TOKEN_BENEFICIARIO_OK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].estadoNuevo").value("PENDIENTE_PROVEIDO"));

        verify(consultaService).listarMisExpedientes(userId, 0, 20, null);
        verify(consultaService).listarMisDepositos(userId, null, null, 0, 20, null);

        // Bloqueo estricto en endpoints internos de personal judicial
        for (String internalUri : List.of(
                "/api/v1/depositos/20",
                "/api/v1/depositos/20/version-vigente",
                "/api/v1/depositos/20/versiones",
                "/api/v1/expedientes/10")) {
            mockMvc.perform(get(internalUri)
                            .header("Authorization", "Bearer " + TOKEN_BENEFICIARIO_OK))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(depositoService, expedienteService);
    }

    @Test
    @DisplayName("Usuario no vinculado (403), recurso ajeno (404 uniforme) y validación de page/size (400)")
    void mapeoErroresYValidacionParametros() throws Exception {
        UUID userId = stubToken(TOKEN_BENEFICIARIO_OK, "benef_juan",
                List.of("BENEFICIARIO"),
                List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR", "BENEFICIARIO_DEPOSITO_CONSULTAR"));

        when(consultaService.listarMisExpedientes(userId, 0, 20, null))
                .thenThrow(new BeneficiarioNoVinculadoException());
        mockMvc.perform(get("/api/v1/mis-expedientes")
                        .header("Authorization", "Bearer " + TOKEN_BENEFICIARIO_OK))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        when(consultaService.obtenerMiDeposito(userId, 888L))
                .thenThrow(new RecursoBeneficiarioNotFoundException());
        mockMvc.perform(get("/api/v1/mis-depositos/888")
                        .header("Authorization", "Bearer " + TOKEN_BENEFICIARIO_OK))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(get("/api/v1/mis-depositos?page=-1")
                        .header("Authorization", "Bearer " + TOKEN_BENEFICIARIO_OK))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(get("/api/v1/mis-expedientes?size=51")
                        .header("Authorization", "Bearer " + TOKEN_BENEFICIARIO_OK))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        when(consultaService.listarMisDepositos(userId, null, null, 0, 20, "versionControl,desc"))
                .thenThrow(new InvalidQueryParameterException("El campo de ordenamiento indicado no está permitido."));
        mockMvc.perform(get("/api/v1/mis-depositos?sort=versionControl,desc")
                        .header("Authorization", "Bearer " + TOKEN_BENEFICIARIO_OK))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }
}
