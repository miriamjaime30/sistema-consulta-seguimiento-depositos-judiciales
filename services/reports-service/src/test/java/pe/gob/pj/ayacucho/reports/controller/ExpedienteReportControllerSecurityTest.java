package pe.gob.pj.ayacucho.reports.controller;

import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.web.servlet.MockMvc;
import pe.gob.pj.ayacucho.reports.dto.AnomalyMetricsResponseDto;
import pe.gob.pj.ayacucho.reports.dto.EventStatusResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteResumenResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteTimelineResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteVersionDto;
import pe.gob.pj.ayacucho.reports.exception.EventoNoEncontradoException;
import pe.gob.pj.ayacucho.reports.exception.GlobalExceptionHandler;
import pe.gob.pj.ayacucho.reports.exception.HistorialNoDisponibleException;
import pe.gob.pj.ayacucho.reports.security.JwtAuthenticationFilter;
import pe.gob.pj.ayacucho.reports.security.JwtTokenValidator;
import pe.gob.pj.ayacucho.reports.security.RestAccessDeniedHandler;
import pe.gob.pj.ayacucho.reports.security.RestAuthenticationEntryPoint;
import pe.gob.pj.ayacucho.reports.security.WebSecurityConfig;
import pe.gob.pj.ayacucho.reports.service.report.ExpedienteReportService;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ExpedienteReportController.class)
@Import({
        WebSecurityConfig.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@DisplayName("Pruebas Exhaustivas de Seguridad REST y Matriz RBAC para reports-service")
class ExpedienteReportControllerSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private ExpedienteReportService reportService;

    @MockBean
    private JwtTokenValidator tokenValidator;

    private void mockTokenClaims(String token, List<String> roles, List<String> authorities) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(UUID.randomUUID().toString())
                .claim("username", "test.user")
                .claim("roles", roles)
                .claim("authorities", authorities)
                .build();
        when(tokenValidator.parseAndValidateClaims(token)).thenReturn(claims);
    }

    // ─────────────────────────────────────────────────────────────────
    // Casos de Fallo de Autenticación (401 Unauthorized)
    // ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Caso 1: Petición sin token Authorization retorna 401 Unauthorized en formato ProblemDetail")
    void sinTokenRetorna401() throws Exception {
        mockMvc.perform(get("/api/v1/reports/expedientes/105/timeline")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("No autenticado"));
    }

    @Test
    @DisplayName("Caso 2: Token JWT inválido retorna 401 Unauthorized")
    void tokenInvalidoRetorna401() throws Exception {
        when(tokenValidator.parseAndValidateClaims("token.invalido"))
                .thenThrow(new BadCredentialsException("Firma criptográfica inválida"));

        mockMvc.perform(get("/api/v1/reports/expedientes/105/timeline")
                        .header("Authorization", "Bearer token.invalido")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    @DisplayName("Caso 3: Token JWT expirado retorna 401 Unauthorized")
    void tokenExpiradoRetorna401() throws Exception {
        when(tokenValidator.parseAndValidateClaims("token.expirado"))
                .thenThrow(new BadCredentialsException("El token JWT ha expirado"));

        mockMvc.perform(get("/api/v1/reports/expedientes/105/timeline")
                        .header("Authorization", "Bearer token.expirado")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    @DisplayName("Caso 4: Token con emisor incorrecto retorna 401 Unauthorized")
    void emisorIncorrectoRetorna401() throws Exception {
        when(tokenValidator.parseAndValidateClaims("token.emisor.malo"))
                .thenThrow(new BadCredentialsException("Emisor inválido en token"));

        mockMvc.perform(get("/api/v1/reports/expedientes/105/timeline")
                        .header("Authorization", "Bearer token.emisor.malo")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    // ─────────────────────────────────────────────────────────────────
    // Casos de Autorización para Timeline y Resumen (REPORTE_CONSULTAR)
    // ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Caso 5: PERSONAL_JUDICIAL con REPORTE_CONSULTAR consulta timeline exitosamente (200 OK)")
    void personalJudicialConsultaTimelineExitosamente() throws Exception {
        mockTokenClaims("token.judicial", List.of("PERSONAL_JUDICIAL"), List.of("REPORTE_CONSULTAR"));

        ExpedienteVersionDto v1 = new ExpedienteVersionDto(
                1L, "00123-2026-0-0501-JR-CI-01", "AYACUCHO", "JUZGADO_ESPECIALIZADO",
                "CIVIL", "1", "TRAMITE", "OBLIGACION DE DAR SUMA DE DINERO",
                Instant.now(), Instant.now(), "PROCESADO"
        );
        ExpedienteTimelineResponseDto timelineDto = new ExpedienteTimelineResponseDto(
                105L, "00123-2026-0-0501-JR-CI-01", 1L, 1L, 1L,
                true, List.of(), false, 0L, List.of(v1)
        );
        when(reportService.obtenerTimeline(105L)).thenReturn(timelineDto);

        mockMvc.perform(get("/api/v1/reports/expedientes/105/timeline")
                        .header("Authorization", "Bearer token.judicial")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expedienteId").value(105))
                .andExpect(jsonPath("$.historialCompleto").value(true))
                .andExpect(jsonPath("$.versiones[0].version").value(1))
                .andExpect(content().string(not(containsString("rawMessageBytes"))))
                .andExpect(content().string(not(containsString("canonicalHash"))));
    }

    @Test
    @DisplayName("Caso 6: PERSONAL_VALIDADOR con REPORTE_CONSULTAR consulta resumen exitosamente (200 OK)")
    void personalValidadorConsultaResumenExitosamente() throws Exception {
        mockTokenClaims("token.validador", List.of("PERSONAL_VALIDADOR"), List.of("REPORTE_CONSULTAR"));

        ExpedienteResumenResponseDto resumenDto = new ExpedienteResumenResponseDto(
                105L, "00123-2026-0-0501-JR-CI-01", "AYACUCHO", "JUZGADO_ESPECIALIZADO",
                "CIVIL", "1", "EN_EJECUCION", "OBLIGACION DE DAR SUMA DE DINERO",
                Instant.now(), Instant.now(), 2L, 2L, 1L, true, false
        );
        when(reportService.obtenerResumen(105L)).thenReturn(resumenDto);

        mockMvc.perform(get("/api/v1/reports/expedientes/105/resumen")
                        .header("Authorization", "Bearer token.validador")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expedienteId").value(105))
                .andExpect(jsonPath("$.estadoActual").value("EN_EJECUCION"))
                .andExpect(jsonPath("$.esHistorialCompleto").value(true))
                .andExpect(content().string(not(containsString("rawMessageBytes"))));
    }

    @Test
    @DisplayName("Caso 7: ADMINISTRADOR (sin REPORTE_CONSULTAR) es bloqueado en timeline con 403 Forbidden")
    void administradorEnTimelineEsBloqueado403() throws Exception {
        mockTokenClaims("token.admin", List.of("ADMINISTRADOR"), List.of("USUARIO_CREAR", "USUARIO_MODIFICAR"));

        mockMvc.perform(get("/api/v1/reports/expedientes/105/timeline")
                        .header("Authorization", "Bearer token.admin")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.title").value("Acceso denegado"));
    }

    @Test
    @DisplayName("Caso 8: ADMINISTRADOR (sin REPORTE_CONSULTAR) es bloqueado en resumen con 403 Forbidden")
    void administradorEnResumenEsBloqueado403() throws Exception {
        mockTokenClaims("token.admin", List.of("ADMINISTRADOR"), List.of("USUARIO_CREAR", "USUARIO_MODIFICAR"));

        mockMvc.perform(get("/api/v1/reports/expedientes/105/resumen")
                        .header("Authorization", "Bearer token.admin")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    @DisplayName("Caso 8B: Usuario con EXPEDIENTE_CONSULTAR y DEPOSITO_REGISTRAR sin REPORTE_CONSULTAR recibe 403 en reports-service")
    void expedienteConsultarSinReporteConsultarRetorna403EnReports() throws Exception {
        mockTokenClaims("token.sin.reporte",
                List.of("PERSONAL_JUDICIAL"),
                List.of("EXPEDIENTE_CONSULTAR", "DEPOSITO_REGISTRAR"));

        mockMvc.perform(get("/api/v1/reports/expedientes/105/timeline")
                        .header("Authorization", "Bearer token.sin.reporte")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.title").value("Acceso denegado"));

        mockMvc.perform(get("/api/v1/reports/expedientes/105/resumen")
                        .header("Authorization", "Bearer token.sin.reporte")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    // ─────────────────────────────────────────────────────────────────
    // Casos de Diagnóstico Administrativo (ROLE_ADMINISTRADOR)
    // ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Caso 9: ADMINISTRADOR consulta estado de evento exitosamente (200 OK)")
    void administradorConsultaEstadoEventoExitosamente() throws Exception {
        mockTokenClaims("token.admin", List.of("ADMINISTRADOR"), List.of("USUARIO_CREAR", "USUARIO_MODIFICAR"));

        UUID eventId = UUID.randomUUID();
        EventStatusResponseDto statusDto = new EventStatusResponseDto(
                eventId, "PROCESADO", "expediente", "105", 2L,
                Instant.now(), Instant.now(), 1, false, null, null
        );
        when(reportService.obtenerEstadoEvento(eventId)).thenReturn(statusDto);

        mockMvc.perform(get("/api/v1/reports/events/" + eventId + "/status")
                        .header("Authorization", "Bearer token.admin")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.estadoInbox").value("PROCESADO"))
                .andExpect(jsonPath("$.poseeAnomalia").value(false));
    }

    @Test
    @DisplayName("Caso 10: ADMINISTRADOR consulta métricas de anomalías exitosamente (200 OK)")
    void administradorConsultaMetricasExitosamente() throws Exception {
        mockTokenClaims("token.admin", List.of("ADMINISTRADOR"), List.of("USUARIO_CREAR", "USUARIO_MODIFICAR"));

        AnomalyMetricsResponseDto metricsDto = new AnomalyMetricsResponseDto(
                5L, 1L, 0L, 4L, 0L, 1L, 2L, 1L, 1L
        );
        when(reportService.obtenerMetricasAnomalias()).thenReturn(metricsDto);

        mockMvc.perform(get("/api/v1/reports/anomalies/metrics")
                        .header("Authorization", "Bearer token.admin")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAnomalias").value(5))
                .andExpect(jsonPath("$.anomaliasCriticas").value(1));
    }

    @Test
    @DisplayName("Caso 11: PERSONAL_JUDICIAL es bloqueado en estado de evento con 403 Forbidden")
    void personalJudicialEnEstadoEventoEsBloqueado403() throws Exception {
        mockTokenClaims("token.judicial", List.of("PERSONAL_JUDICIAL"), List.of("REPORTE_CONSULTAR"));

        UUID eventId = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/reports/events/" + eventId + "/status")
                        .header("Authorization", "Bearer token.judicial")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    @DisplayName("Caso 12: PERSONAL_VALIDADOR es bloqueado en métricas de anomalías con 403 Forbidden")
    void personalValidadorEnMetricasEsBloqueado403() throws Exception {
        mockTokenClaims("token.validador", List.of("PERSONAL_VALIDADOR"), List.of("REPORTE_CONSULTAR"));

        mockMvc.perform(get("/api/v1/reports/anomalies/metrics")
                        .header("Authorization", "Bearer token.validador")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    // ─────────────────────────────────────────────────────────────────
    // Casos de Validación de Parámetros y Recursos No Encontrados
    // ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Parámetro expedienteId menor o igual a cero retorna 400 Bad Request")
    void parametroExpedienteInvalidoRetorna400() throws Exception {
        mockTokenClaims("token.judicial", List.of("PERSONAL_JUDICIAL"), List.of("REPORTE_CONSULTAR"));

        mockMvc.perform(get("/api/v1/reports/expedientes/-1/timeline")
                        .header("Authorization", "Bearer token.judicial")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("Expediente sin historial disponible retorna 404 Not Found con mensaje institucional")
    void expedienteSinHistorialRetorna404() throws Exception {
        mockTokenClaims("token.judicial", List.of("PERSONAL_JUDICIAL"), List.of("REPORTE_CONSULTAR"));
        when(reportService.obtenerTimeline(99999L)).thenThrow(new HistorialNoDisponibleException(99999L));

        mockMvc.perform(get("/api/v1/reports/expedientes/99999/timeline")
                        .header("Authorization", "Bearer token.judicial")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Historial no disponible"))
                .andExpect(jsonPath("$.detail").value(containsString("No se encontró historial disponible para el expediente con ID 99999")));
    }

    @Test
    @DisplayName("Evento no encontrado retorna 404 Not Found con formato RFC 7807")
    void eventoNoEncontradoRetorna404() throws Exception {
        mockTokenClaims("token.admin", List.of("ADMINISTRADOR"), List.of("USUARIO_CREAR"));
        UUID eventId = UUID.randomUUID();
        when(reportService.obtenerEstadoEvento(eventId)).thenThrow(new EventoNoEncontradoException(eventId));

        mockMvc.perform(get("/api/v1/reports/events/" + eventId + "/status")
                        .header("Authorization", "Bearer token.admin")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Evento no encontrado"));
    }
}
