package pe.gob.pj.ayacucho.judicial.report.controller;

import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import pe.gob.pj.ayacucho.judicial.config.WebSecurityConfig;
import pe.gob.pj.ayacucho.judicial.report.service.DepositoReporteService;
import pe.gob.pj.ayacucho.judicial.security.JudicialAccessDeniedHandler;
import pe.gob.pj.ayacucho.judicial.security.JudicialAuthenticationEntryPoint;
import pe.gob.pj.ayacucho.judicial.security.JwtAuthenticationFilter;
import pe.gob.pj.ayacucho.judicial.security.JwtTokenValidator;
import pe.gob.pj.ayacucho.judicial.shared.exception.GlobalExceptionHandler;
import pe.gob.pj.ayacucho.judicial.shared.exception.RecursoBeneficiarioNotFoundException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = MisDepositosReporteController.class)
@Import({
        WebSecurityConfig.class,
        JwtAuthenticationFilter.class,
        JudicialAuthenticationEntryPoint.class,
        JudicialAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@DisplayName("Seguridad y Control de Acceso — MisDepositosReporteController")
class MisDepositosReporteSecurityTest {

    private static final String TOKEN_BENEFICIARIO_OK = "token.beneficiario.valido";
    private static final String TOKEN_BENEFICIARIO_SIN_PERMISO = "token.beneficiario.sin.permiso";
    private static final String TOKEN_PERSONAL_JUDICIAL = "token.personal.judicial";
    private static final String TOKEN_ADMIN = "token.admin";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private JwtTokenValidator tokenValidator;

    @MockBean
    private DepositoReporteService reporteService;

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
    @DisplayName("Rechaza solicitudes anónimas sin token con 401 Unauthorized")
    void descargarReporte_sinToken_retorna401() throws Exception {
        mockMvc.perform(get("/api/v1/mis-depositos/reporte-pdf"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(get("/api/v1/mis-expedientes/1/reporte-pdf"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        verifyNoInteractions(reporteService);
    }

    @Test
    @DisplayName("Rechaza usuarios con roles internos (PERSONAL_JUDICIAL, ADMIN) o sin rol BENEFICIARIO con 403 Forbidden")
    void descargarReporte_rolesNoAutorizados_retorna403() throws Exception {
        stubToken(TOKEN_PERSONAL_JUDICIAL, "pj_user", List.of("PERSONAL_JUDICIAL"),
                List.of("DEPOSITO_REGISTRAR", "EXPEDIENTE_CONSULTAR"));
        stubToken(TOKEN_ADMIN, "admin_user", List.of("ADMINISTRADOR"),
                List.of("USUARIO_CREAR"));
        stubToken(TOKEN_BENEFICIARIO_SIN_PERMISO, "benef_sin_permiso", List.of("BENEFICIARIO"), List.of());

        for (String token : List.of(TOKEN_PERSONAL_JUDICIAL, TOKEN_ADMIN, TOKEN_BENEFICIARIO_SIN_PERMISO)) {
            mockMvc.perform(get("/api/v1/mis-depositos/reporte-pdf")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/mis-expedientes/1/reporte-pdf")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden());
        }

        verifyNoInteractions(reporteService);
    }

    @Test
    @DisplayName("Beneficiario autenticado descarga reporte consolidado con cabeceras de seguridad y SHA-256")
    void descargarReporteConsolidado_beneficiarioAutorizado_retornaPdf200() throws Exception {
        UUID idUsuario = stubToken(TOKEN_BENEFICIARIO_OK, "carlos_benef",
                List.of("BENEFICIARIO"), List.of("BENEFICIARIO_DEPOSITO_CONSULTAR", "BENEFICIARIO_EXPEDIENTE_CONSULTAR"));

        byte[] fakePdfBytes = "%PDF-1.4 Mock PDF Stream Content".getBytes(StandardCharsets.UTF_8);
        String mockHash = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
        String mockFilename = "reporte_depositos_20261127_100000.pdf";

        when(reporteService.generarReporteConsolidadoMisDepositos(eq(idUsuario), any(), any()))
                .thenReturn(new DepositoReporteService.ReporteDescargaResultado(fakePdfBytes, mockHash, mockFilename));

        mockMvc.perform(get("/api/v1/mis-depositos/reporte-pdf")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN_BENEFICIARIO_OK))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string("X-Report-SHA256", mockHash))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store, no-cache, must-revalidate, max-age=0"))
                .andExpect(header().string(HttpHeaders.PRAGMA, "no-cache"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + mockFilename + "\""))
                .andExpect(content().bytes(fakePdfBytes));
    }

    @Test
    @DisplayName("Beneficiario autenticado descarga reporte por expediente con cabeceras correctas")
    void descargarReporteExpediente_beneficiarioAutorizado_retornaPdf200() throws Exception {
        UUID idUsuario = stubToken(TOKEN_BENEFICIARIO_OK, "carlos_benef",
                List.of("BENEFICIARIO"), List.of("BENEFICIARIO_DEPOSITO_CONSULTAR", "BENEFICIARIO_EXPEDIENTE_CONSULTAR"));

        byte[] fakePdfBytes = "%PDF-1.4 Mock PDF Stream For Expediente".getBytes(StandardCharsets.UTF_8);
        String mockHash = "a1b2c3d4e5f67890123456789abcdef0123456789abcdef0123456789abcdef0";
        String mockFilename = "reporte_depositos_20261127_100000_exp_22.pdf";

        when(reporteService.generarReporteExpedienteMisDepositos(eq(idUsuario), eq(22L), any(), any()))
                .thenReturn(new DepositoReporteService.ReporteDescargaResultado(fakePdfBytes, mockHash, mockFilename));

        mockMvc.perform(get("/api/v1/mis-expedientes/22/reporte-pdf")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN_BENEFICIARIO_OK))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string("X-Report-SHA256", mockHash))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store, no-cache, must-revalidate, max-age=0"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + mockFilename + "\""))
                .andExpect(content().bytes(fakePdfBytes));
    }

    @Test
    @DisplayName("Retorna 404 Not Found si el beneficiario intenta descargar reporte de un expediente que no le pertenece")
    void descargarReporteExpediente_expedienteNoAsignado_retorna404() throws Exception {
        UUID idUsuario = stubToken(TOKEN_BENEFICIARIO_OK, "carlos_benef",
                List.of("BENEFICIARIO"), List.of("BENEFICIARIO_DEPOSITO_CONSULTAR", "BENEFICIARIO_EXPEDIENTE_CONSULTAR"));

        when(reporteService.generarReporteExpedienteMisDepositos(eq(idUsuario), eq(999L), any(), any()))
                .thenThrow(new RecursoBeneficiarioNotFoundException());

        mockMvc.perform(get("/api/v1/mis-expedientes/999/reporte-pdf")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN_BENEFICIARIO_OK))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }
}
