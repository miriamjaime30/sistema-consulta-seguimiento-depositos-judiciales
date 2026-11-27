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
import pe.gob.pj.ayacucho.judicial.beneficiary.controller.BeneficiarioController;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.BeneficiarioResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.CorregirVinculacionUsuarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.DesvincularUsuarioBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.VincularUsuarioBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.BeneficiarioService;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.BeneficiarioVinculacionService;
import pe.gob.pj.ayacucho.judicial.config.WebSecurityConfig;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioYaVinculadoException;
import pe.gob.pj.ayacucho.judicial.shared.exception.GlobalExceptionHandler;
import pe.gob.pj.ayacucho.judicial.shared.exception.IdentityServiceUnavailableException;
import pe.gob.pj.ayacucho.judicial.shared.exception.UsuarioDestinoInvalidoException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = BeneficiarioController.class)
@Import({
        WebSecurityConfig.class,
        JwtAuthenticationFilter.class,
        JudicialAuthenticationEntryPoint.class,
        JudicialAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@DisplayName("Seguridad RBAC @WebMvcTest — Vinculación de cuenta de beneficiario")
class BeneficiarioVinculacionSecurityTest {

    private static final String TOKEN_SIN_PERMISO_ADMIN = "token.admin.sin.permiso";
    private static final String TOKEN_VALIDADOR = "token.validador";
    private static final String TOKEN_BENEFICIARIO = "token.beneficiario";
    private static final String TOKEN_JUDICIAL_SIN_PERMISO = "token.judicial.sin.vincular";
    private static final String TOKEN_JUDICIAL_AUTORIZADO = "token.judicial.con.vincular";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private JwtTokenValidator tokenValidator;

    @MockBean
    private BeneficiarioService beneficiarioService;

    @MockBean
    private BeneficiarioVinculacionService vinculacionService;

    private UUID stubToken(String token, String username, List<String> roles, List<String> authorities) {
        UUID actorId = UUID.randomUUID();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(actorId.toString())
                .claim("username", username)
                .claim("roles", roles)
                .claim("authorities", authorities)
                .build();
        when(tokenValidator.parseAndValidateClaims(token)).thenReturn(claims);
        return actorId;
    }

    @Test
    @DisplayName("Endpoints de vinculación rechazan sin autenticación con 401")
    void endpointsVinculacion_sinToken_retorna401() throws Exception {
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();

        mockMvc.perform(put("/api/v1/beneficiarios/1/vinculacion-usuario")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VincularUsuarioBeneficiarioRequest(u1, null))))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/v1/beneficiarios/1/vinculacion-usuario/corregir")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CorregirVinculacionUsuarioRequest(u1, u2, "Motivo válido >= 10"))))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/beneficiarios/1/vinculacion-usuario/desvincular")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DesvincularUsuarioBeneficiarioRequest(u1, "Motivo válido >= 10"))))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(vinculacionService);
    }

    @Test
    @DisplayName("ADMINISTRADOR, PERSONAL_VALIDADOR, BENEFICIARIO y PERSONAL_JUDICIAL sin BENEFICIARIO_VINCULAR_USUARIO reciben 403")
    void endpointsVinculacion_rolesSinPermiso_retorna403() throws Exception {
        stubToken(TOKEN_SIN_PERMISO_ADMIN, "admin", List.of("ADMINISTRADOR"),
                List.of("USUARIO_CREAR", "USUARIO_MODIFICAR"));
        stubToken(TOKEN_VALIDADOR, "validador", List.of("PERSONAL_VALIDADOR"),
                List.of("DEPOSITO_VALIDAR", "ASOCIACION_REVOCAR_VALIDAR"));
        stubToken(TOKEN_BENEFICIARIO, "benef", List.of("BENEFICIARIO"), List.of());
        stubToken(TOKEN_JUDICIAL_SIN_PERMISO, "jperez", List.of("PERSONAL_JUDICIAL"),
                List.of("DEPOSITO_REGISTRAR", "EXPEDIENTE_CONSULTAR"));

        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        String linkBody = objectMapper.writeValueAsString(new VincularUsuarioBeneficiarioRequest(u1, null));
        String fixBody = objectMapper.writeValueAsString(
                new CorregirVinculacionUsuarioRequest(u1, u2, "Corrección por error de homonimia"));
        String unlinkBody = objectMapper.writeValueAsString(
                new DesvincularUsuarioBeneficiarioRequest(u1, "Solicitud formal de desvinculación"));

        for (String token : List.of(
                TOKEN_SIN_PERMISO_ADMIN,
                TOKEN_VALIDADOR,
                TOKEN_BENEFICIARIO,
                TOKEN_JUDICIAL_SIN_PERMISO)) {
            mockMvc.perform(put("/api/v1/beneficiarios/1/vinculacion-usuario")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(linkBody))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/beneficiarios/1/vinculacion-usuario/corregir")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(fixBody))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/beneficiarios/1/vinculacion-usuario/desvincular")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(unlinkBody))
                    .andExpect(status().isForbidden());
        }

        verifyNoInteractions(vinculacionService);
    }

    @Test
    @DisplayName("PERSONAL_JUDICIAL con BENEFICIARIO_VINCULAR_USUARIO accede a los 3 endpoints con propagación de Bearer y correlation")
    void endpointsVinculacion_conPermiso_200Ok() throws Exception {
        UUID actorId = stubToken(TOKEN_JUDICIAL_AUTORIZADO, "jperez",
                List.of("PERSONAL_JUDICIAL"),
                List.of("DEPOSITO_REGISTRAR", "BENEFICIARIO_VINCULAR_USUARIO"));
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();

        BeneficiarioResponse linkedResp = new BeneficiarioResponse(
                10L, u1, "12345678", "Ana", "Quispe", null, null, null, Instant.now());
        when(vinculacionService.vincularUsuario(eq(10L), any(), eq(actorId),
                eq(TOKEN_JUDICIAL_AUTORIZADO), eq("corr-abc"), any()))
                .thenReturn(linkedResp);

        mockMvc.perform(put("/api/v1/beneficiarios/10/vinculacion-usuario")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL_AUTORIZADO)
                        .header("X-Correlation-Id", "corr-abc")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VincularUsuarioBeneficiarioRequest(u1, "Verificado"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idBeneficiario").value(10))
                .andExpect(jsonPath("$.idUsuario").value(u1.toString()));

        BeneficiarioResponse correctedResp = new BeneficiarioResponse(
                10L, u2, "12345678", "Ana", "Quispe", null, null, null, Instant.now());
        when(vinculacionService.corregirVinculacion(eq(10L), any(), eq(actorId),
                eq(TOKEN_JUDICIAL_AUTORIZADO), eq("corr-def"), any()))
                .thenReturn(correctedResp);

        mockMvc.perform(post("/api/v1/beneficiarios/10/vinculacion-usuario/corregir")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL_AUTORIZADO)
                        .header("X-Correlation-Id", "corr-def")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CorregirVinculacionUsuarioRequest(u1, u2, "Corrección formal validada"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idUsuario").value(u2.toString()));

        BeneficiarioResponse unlinkedResp = new BeneficiarioResponse(
                10L, null, "12345678", "Ana", "Quispe", null, null, null, Instant.now());
        when(vinculacionService.desvincularUsuario(eq(10L), any(), eq(actorId), any()))
                .thenReturn(unlinkedResp);

        mockMvc.perform(post("/api/v1/beneficiarios/10/vinculacion-usuario/desvincular")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL_AUTORIZADO)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new DesvincularUsuarioBeneficiarioRequest(u2, "Desvinculación por solicitud escrita"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idUsuario").doesNotExist());

        verify(vinculacionService).vincularUsuario(eq(10L), any(), eq(actorId),
                eq(TOKEN_JUDICIAL_AUTORIZADO), eq("corr-abc"), any());
    }

    @Test
    @DisplayName("Validación de payload (400) y mapeo RFC 7807 para 409, 422 y 503")
    void endpointsVinculacion_validacionYMapeoErrores() throws Exception {
        UUID actorId = stubToken(TOKEN_JUDICIAL_AUTORIZADO, "jperez",
                List.of("PERSONAL_JUDICIAL"), List.of("BENEFICIARIO_VINCULAR_USUARIO"));
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();

        // 400 Bad Request: motivo muy corto en corregir
        mockMvc.perform(post("/api/v1/beneficiarios/10/vinculacion-usuario/corregir")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL_AUTORIZADO)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CorregirVinculacionUsuarioRequest(u1, u2, "corto"))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 409 Conflict
        when(vinculacionService.vincularUsuario(eq(10L), any(), eq(actorId), any(), any(), any()))
                .thenThrow(new BeneficiarioYaVinculadoException("Ya vinculado"));
        mockMvc.perform(put("/api/v1/beneficiarios/10/vinculacion-usuario")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL_AUTORIZADO)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VincularUsuarioBeneficiarioRequest(u1, null))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 422 Unprocessable Entity
        when(vinculacionService.vincularUsuario(eq(10L), any(), eq(actorId), any(), any(), any()))
                .thenThrow(new UsuarioDestinoInvalidoException("Cuenta híbrida rechazada"));
        mockMvc.perform(put("/api/v1/beneficiarios/10/vinculacion-usuario")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL_AUTORIZADO)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VincularUsuarioBeneficiarioRequest(u1, null))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 503 Service Unavailable
        when(vinculacionService.vincularUsuario(eq(10L), any(), eq(actorId), any(), any(), any()))
                .thenThrow(new IdentityServiceUnavailableException("Identity fuera de servicio"));
        mockMvc.perform(put("/api/v1/beneficiarios/10/vinculacion-usuario")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL_AUTORIZADO)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VincularUsuarioBeneficiarioRequest(u1, null))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }
}
