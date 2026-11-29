package pe.gob.pj.ayacucho.identity.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import pe.gob.pj.ayacucho.identity.config.SecurityConfig;
import pe.gob.pj.ayacucho.identity.dto.request.ChangePasswordRequest;
import pe.gob.pj.ayacucho.identity.dto.request.PasswordRecoveryConfirmRequest;
import pe.gob.pj.ayacucho.identity.dto.request.PasswordRecoveryRequest;
import pe.gob.pj.ayacucho.identity.exception.DistributedProtectionUnavailableException;
import pe.gob.pj.ayacucho.identity.exception.GlobalExceptionHandler;
import pe.gob.pj.ayacucho.identity.exception.InvalidCredentialsException;
import pe.gob.pj.ayacucho.identity.exception.InvalidRecoveryTokenException;
import pe.gob.pj.ayacucho.identity.exception.RecoveryRateLimitExceededException;
import pe.gob.pj.ayacucho.identity.security.JwtAccessDeniedHandler;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationEntryPoint;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationFilter;
import pe.gob.pj.ayacucho.identity.security.RsaKeyProvider;
import pe.gob.pj.ayacucho.identity.security.TokenService;
import pe.gob.pj.ayacucho.identity.security.UserPrincipal;
import pe.gob.pj.ayacucho.identity.service.PasswordRecoveryService;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PasswordRecoveryController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        JwtAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@DisplayName("Pruebas Web MVC: PasswordRecoveryController (RF-04)")
class PasswordRecoveryControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private PasswordRecoveryService passwordRecoveryService;

    @MockBean
    private TokenService tokenService;

    @MockBean
    private RsaKeyProvider rsaKeyProvider;

    @Test
    @DisplayName("Solicitud de recuperación pública retorna 202 con mensaje neutral y sin filtrar token ni correo")
    void requestRecoveryIsPublicAndNeutral() throws Exception {
        doNothing().when(passwordRecoveryService).requestRecovery(any(), any());

        mockMvc.perform(post("/api/v1/auth/password-recovery/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PasswordRecoveryRequest("fixture-user-016@example.test"))))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.message", is(containsString("recibirá instrucciones"))))
                .andExpect(content().string(not(containsString("fixture-user-016@example.test"))));

        verify(passwordRecoveryService).requestRecovery(any(PasswordRecoveryRequest.class), any());
    }

    @Test
    @DisplayName("Exceso de tasa en recuperación retorna HTTP 429 Problem Details")
    void rateLimitReturns429() throws Exception {
        doThrow(new RecoveryRateLimitExceededException("Límite temporal excedido"))
                .when(passwordRecoveryService).requestRecovery(any(), any());

        mockMvc.perform(post("/api/v1/auth/password-recovery/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PasswordRecoveryRequest("fixture-user-001@example.test"))))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status", is(429)));
    }

    @Test
    @DisplayName("Indisponibilidad de Redis en recuperación retorna HTTP 503 Fail-Closed")
    void redisOutageReturns503() throws Exception {
        doThrow(new DistributedProtectionUnavailableException("Redis no disponible"))
                .when(passwordRecoveryService).requestRecovery(any(), any());

        mockMvc.perform(post("/api/v1/auth/password-recovery/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PasswordRecoveryRequest("fixture-user-033@example.test"))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status", is(503)));
    }

    @Test
    @DisplayName("Confirmación pública válida retorna HTTP 204 y token inválido retorna HTTP 400")
    void confirmRecoveryReturns204AndRejectsInvalidTokenWith400() throws Exception {
        PasswordRecoveryConfirmRequest validReq = new PasswordRecoveryConfirmRequest(
                "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-AaBb", "NuevaClave#2026!");

        doNothing().when(passwordRecoveryService).confirmRecovery(any(), any());
        mockMvc.perform(post("/api/v1/auth/password-recovery/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validReq)))
                .andExpect(status().isNoContent());

        doThrow(new InvalidRecoveryTokenException("Token inválido o expirado"))
                .when(passwordRecoveryService).confirmRecovery(any(), any());
        mockMvc.perform(post("/api/v1/auth/password-recovery/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)));
    }

    @Test
    @DisplayName("Cambio de contraseña exige JWT autenticado (401 sin token) y funciona para UserPrincipal (204)")
    void changePasswordRequiresAuthenticationAndProcessesValidRequest() throws Exception {
        ChangePasswordRequest req = new ChangePasswordRequest("Actual#2026!", "NuevaSegura#2026!");

        mockMvc.perform(post("/api/v1/auth/change-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)));
        verifyNoInteractions(passwordRecoveryService);

        UUID userId = UUID.randomUUID();
        UserPrincipal principal = new UserPrincipal(
                userId, "benef.test", "fixture-user-011@example.test",
                Set.of("BENEFICIARIO"), Set.of("BENEFICIARIO_DEPOSITO_CONSULTAR"));
        var auth = new UsernamePasswordAuthenticationToken(principal, null, List.of());

        doNothing().when(passwordRecoveryService).changePassword(eq(userId), any(), any());

        mockMvc.perform(post("/api/v1/auth/change-password")
                        .with(authentication(auth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isNoContent());

        verify(passwordRecoveryService).changePassword(eq(userId), eq(req), any());
    }

    @Test
    @DisplayName("Cambio de contraseña con clave actual incorrecta retorna HTTP 401")
    void changePasswordWithWrongCurrentReturns401() throws Exception {
        UUID userId = UUID.randomUUID();
        UserPrincipal principal = new UserPrincipal(
                userId, "benef.test", "fixture-user-011@example.test",
                Set.of("BENEFICIARIO"), Set.of("BENEFICIARIO_DEPOSITO_CONSULTAR"));
        var auth = new UsernamePasswordAuthenticationToken(principal, null, List.of());

        doThrow(new InvalidCredentialsException("Contraseña actual incorrecta"))
                .when(passwordRecoveryService).changePassword(eq(userId), any(), any());

        mockMvc.perform(post("/api/v1/auth/change-password")
                        .with(authentication(auth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ChangePasswordRequest("Incorrecta#1", "NuevaSegura#2026!"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)));
    }
}
