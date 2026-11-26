package pe.gob.pj.ayacucho.identity.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import pe.gob.pj.ayacucho.identity.config.SecurityConfig;
import pe.gob.pj.ayacucho.identity.dto.audit.AuditEventResponse;
import pe.gob.pj.ayacucho.identity.exception.GlobalExceptionHandler;
import pe.gob.pj.ayacucho.identity.security.JwtAccessDeniedHandler;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationEntryPoint;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationFilter;
import pe.gob.pj.ayacucho.identity.security.RsaKeyProvider;
import pe.gob.pj.ayacucho.identity.security.TokenService;
import pe.gob.pj.ayacucho.identity.service.AuditQueryService;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AuditController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        JwtAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@DisplayName("Pruebas Web MVC: AuditController y Autorización RF-40")
class AuditControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private AuditQueryService auditQueryService;

    @MockBean
    private TokenService tokenService;

    @MockBean
    private RsaKeyProvider rsaKeyProvider;

    @Test
    @DisplayName("Sin autenticación retorna HTTP 401 Unauthorized")
    void unauthenticatedReturns401() throws Exception {
        mockMvc.perform(get("/api/v1/audit/events"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)));

        verifyNoInteractions(auditQueryService);
    }

    @Test
    @WithMockUser(authorities = {"ROLE_BENEFICIARIO", "BENEFICIARIO_DEPOSITO_CONSULTAR"})
    @DisplayName("BENEFICIARIO recibe HTTP 403 Forbidden al consultar auditoría")
    void beneficiarioReturns403() throws Exception {
        mockMvc.perform(get("/api/v1/audit/events"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)));

        verifyNoInteractions(auditQueryService);
    }

    @Test
    @WithMockUser(authorities = {"ROLE_PERSONAL_JUDICIAL", "USUARIO_CONSULTAR"})
    @DisplayName("PERSONAL_JUDICIAL sin AUDITORIA_IDENTITY_CONSULTAR recibe HTTP 403 Forbidden")
    void personalJudicialReturns403() throws Exception {
        mockMvc.perform(get("/api/v1/audit/events"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)));

        verifyNoInteractions(auditQueryService);
    }

    @Test
    @WithMockUser(authorities = {"ROLE_PERSONAL_VALIDADOR", "DEPOSITO_VALIDAR"})
    @DisplayName("PERSONAL_VALIDADOR recibe HTTP 403 Forbidden")
    void personalValidadorReturns403() throws Exception {
        mockMvc.perform(get("/api/v1/audit/events"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)));

        verifyNoInteractions(auditQueryService);
    }

    @Test
    @WithMockUser(authorities = {"ROLE_ADMINISTRADOR", "USUARIO_CREAR"})
    @DisplayName("ADMINISTRADOR sin autoridad AUDITORIA_IDENTITY_CONSULTAR recibe HTTP 403 Forbidden")
    void adminWithoutAuditPermissionReturns403() throws Exception {
        mockMvc.perform(get("/api/v1/audit/events"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)));

        verifyNoInteractions(auditQueryService);
    }

    @Test
    @WithMockUser(authorities = {"ROLE_ADMINISTRADOR", "AUDITORIA_IDENTITY_CONSULTAR"})
    @DisplayName("Con AUDITORIA_IDENTITY_CONSULTAR retorna página de eventos sanitizados HTTP 200")
    void authorizedAdminGetsAuditEvents() throws Exception {
        UUID actorId = UUID.randomUUID();
        AuditEventResponse item = new AuditEventResponse(
                10L,
                actorId,
                "admin.pj",
                "LOGIN_EXITOSO",
                "SESION",
                actorId.toString(),
                objectMapper.readTree("{\"roles\":[\"ADMINISTRADOR\"]}"),
                "10.10.1.5",
                Instant.parse("2026-12-01T15:30:00Z")
        );
        Page<AuditEventResponse> page = new PageImpl<>(List.of(item), PageRequest.of(0, 20), 1);
        when(auditQueryService.searchAuditEvents(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(page);

        mockMvc.perform(get("/api/v1/audit/events")
                        .param("operacion", "LOGIN_EXITOSO")
                        .param("page", "0")
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].operacion", is("LOGIN_EXITOSO")))
                .andExpect(jsonPath("$.content[0].nombreUsuarioOperacion", is("admin.pj")))
                .andExpect(jsonPath("$.totalElements", is(1)));

        verify(auditQueryService).searchAuditEvents(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @WithMockUser(authorities = {"AUDITORIA_IDENTITY_CONSULTAR"})
    @DisplayName("Parámetro usuarioId con UUID mal formado retorna HTTP 400 Problem Details")
    void invalidUuidReturns400() throws Exception {
        mockMvc.perform(get("/api/v1/audit/events")
                        .param("usuarioId", "no-es-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)));

        verifyNoInteractions(auditQueryService);
    }

    @Test
    @WithMockUser(authorities = {"AUDITORIA_IDENTITY_CONSULTAR"})
    @DisplayName("Reglas de negocio inválidas (size > 100 / sort inválido / from > until) retornan HTTP 400")
    void illegalArgumentFromServiceReturns400() throws Exception {
        when(auditQueryService.searchAuditEvents(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalArgumentException("El tamaño de página debe estar entre 1 y 100."));

        mockMvc.perform(get("/api/v1/audit/events")
                        .param("size", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.detail", is("El tamaño de página debe estar entre 1 y 100.")));
    }
}
