package pe.gob.pj.ayacucho.judicial.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.web.servlet.MockMvc;
import pe.gob.pj.ayacucho.judicial.beneficiary.controller.AsociacionController;
import pe.gob.pj.ayacucho.judicial.beneficiary.controller.BeneficiarioController;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.CrearAsociacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.RegistrarBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.AsociacionService;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.BeneficiarioService;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.BeneficiarioVinculacionService;
import pe.gob.pj.ayacucho.judicial.change_request.controller.SolicitudCambioController;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.PageResponse;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
import pe.gob.pj.ayacucho.judicial.config.WebSecurityConfig;
import pe.gob.pj.ayacucho.judicial.deposit.controller.DepositoController;
import pe.gob.pj.ayacucho.judicial.deposit.dto.DepositoVersionResponse;
import pe.gob.pj.ayacucho.judicial.deposit.dto.NuevaVersionDepositoRequest;
import pe.gob.pj.ayacucho.judicial.deposit.dto.RegistrarDepositoRequest;
import pe.gob.pj.ayacucho.judicial.deposit.service.DepositoService;
import pe.gob.pj.ayacucho.judicial.expediente.controller.ExpedienteController;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ActualizarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.dto.RegistrarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.service.ExpedienteService;
import pe.gob.pj.ayacucho.judicial.shared.exception.DepositoNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.GlobalExceptionHandler;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.test.web.servlet.MvcResult;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Suite integral @WebMvcTest de seguridad y matriz RBAC granular para los 5 controladores
 * de judicial-service (TASK-RBAC-02 §2.1, §2.2, §2.3, §2.4 y §4.2).
 */
@WebMvcTest(controllers = {
        ExpedienteController.class,
        DepositoController.class,
        BeneficiarioController.class,
        AsociacionController.class,
        SolicitudCambioController.class
})
@Import({
        WebSecurityConfig.class,
        JwtAuthenticationFilter.class,
        JudicialAuthenticationEntryPoint.class,
        JudicialAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@DisplayName("Matriz RBAC Granular @WebMvcTest — Controladores de judicial-service (TASK-RBAC-02)")
class JudicialControllersRbacSecurityTest {

    private static final String TOKEN_JUDICIAL = "token.personal.judicial";
    private static final String TOKEN_VALIDADOR = "token.personal.validador";
    private static final String TOKEN_ADMIN = "token.administrador";
    private static final String TOKEN_JUDICIAL_SIN_CONSULTA_EXP = "token.judicial.sin.exp";
    private static final String TOKEN_INVALIDO = "token.invalido";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private JwtTokenValidator tokenValidator;

    @MockBean
    private ExpedienteService expedienteService;

    @MockBean
    private DepositoService depositoService;

    @MockBean
    private BeneficiarioService beneficiarioService;

    @MockBean
    private BeneficiarioVinculacionService beneficiarioVinculacionService;

    @MockBean
    private AsociacionService asociacionService;

    @MockBean
    private SolicitudCambioService solicitudCambioService;

    private void stubToken(String token, String username, List<String> roles, List<String> authorities) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(UUID.randomUUID().toString())
                .claim("username", username)
                .claim("roles", roles)
                .claim("authorities", authorities)
                .build();
        when(tokenValidator.parseAndValidateClaims(token)).thenReturn(claims);
    }

    private void stubPersonalJudicial() {
        stubToken(
                TOKEN_JUDICIAL,
                "jperez",
                List.of("PERSONAL_JUDICIAL"),
                List.of(
                        "DEPOSITO_REGISTRAR",
                        "EXPEDIENTE_CONSULTAR",
                        "REPORTE_CONSULTAR",
                        "ASOCIACION_CONSULTAR",
                        "ASOCIACION_REVOCAR_SOLICITAR"
                )
        );
    }

    private void stubPersonalValidador() {
        stubToken(
                TOKEN_VALIDADOR,
                "mvalenzuela",
                List.of("PERSONAL_VALIDADOR"),
                List.of(
                        "DEPOSITO_VALIDAR",
                        "EXPEDIENTE_CONSULTAR",
                        "REPORTE_CONSULTAR",
                        "ASOCIACION_CONSULTAR",
                        "ASOCIACION_REVOCAR_VALIDAR"
                )
        );
    }

    private void stubAdministrador() {
        stubToken(
                TOKEN_ADMIN,
                "admin_user",
                List.of("ADMINISTRADOR"),
                List.of("USUARIO_CREAR", "USUARIO_MODIFICAR")
        );
    }

    private String validExpedienteJson() throws Exception {
        return objectMapper.writeValueAsString(new RegistrarExpedienteRequest(
                "00347-2024-0-AYAC-JR-FA-01", 2024, "AYAC", "JR", "FA", "01",
                "ALIMENTOS", "Dr. GARCIA", "Sra. LOPEZ"
        ));
    }

    private String validActualizarExpedienteJson() throws Exception {
        return objectMapper.writeValueAsString(new ActualizarExpedienteRequest(
                "EN_EJECUCION", "CIVIL", null, null
        ));
    }

    private String validDepositoJson() throws Exception {
        return objectMapper.writeValueAsString(new RegistrarDepositoRequest(
                1L, 1L, "DEP-2026-0001", "Juan Depositante", "PEN",
                new BigDecimal("1500.00"), Instant.parse("2026-11-25T10:00:00Z"),
                "Juzgado de Paz", "Sec. Quispe", "Ana Demandante", "Luis Demandado", "Pensión"
        ));
    }

    private String validNuevaVersionJson() throws Exception {
        return objectMapper.writeValueAsString(new NuevaVersionDepositoRequest(
                "Juzgado de Paz", "Sec. Quispe", "Ana Demandante", "Luis Demandado",
                "Juan Depositante", new BigDecimal("1800.00"), "PEN",
                "Pensión", "Actualización de monto"
        ));
    }

    private String validBeneficiarioJson() throws Exception {
        return objectMapper.writeValueAsString(new RegistrarBeneficiarioRequest(
                "12345678", "María", "López Quispe", "+51 900 000 001",
                "maria@example.test", "Jr. Lima 100"
        ));
    }

    private String validAsociacionJson() throws Exception {
        return objectMapper.writeValueAsString(new CrearAsociacionRequest(
                1L, 1L, "TITULAR", null, null, "Asociación inicial",
                // TASK-UX-03C (D5): identificadores verificados obligatorios.
                "00100-2026-0-AYAC-JR-FA-01", "12345678"
        ));
    }

    private String validSolicitudJson() throws Exception {
        return objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                10L, null, TipoCambio.MODIFICACION_DEPOSITO,
                "{\"monto\":1500}", "{\"monto\":1800}", null
        ));
    }

    @Nested
    @DisplayName("1. Autenticación HTTP 401 — Peticiones sin token o con JWT inválido")
    class UnauthenticatedAccessTests {

        @Test
        @DisplayName("Peticiones sin cabecera Authorization retornan HTTP 401 ProblemDetail en los 5 controladores")
        void missingAuthorizationReturns401AcrossControllers() throws Exception {
            mockMvc.perform(get("/api/v1/expedientes/1"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(401))
                    .andExpect(jsonPath("$.title").value("No autenticado"));

            mockMvc.perform(get("/api/v1/expedientes/numero/00347-2024-0-AYAC-JR-FA-01"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));

            mockMvc.perform(get("/api/v1/depositos/1"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));

            mockMvc.perform(get("/api/v1/beneficiarios/1"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));

            mockMvc.perform(post("/api/v1/asociaciones/1/revocar")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"motivo\":\"auditoria\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));

            mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));
        }

        @Test
        @DisplayName("Token JWT inválido o expirado retorna HTTP 401 sin ejecutar ningún servicio")
        void invalidTokenReturns401() throws Exception {
            when(tokenValidator.parseAndValidateClaims(TOKEN_INVALIDO))
                    .thenThrow(new BadCredentialsException("Token expirado"));

            mockMvc.perform(get("/api/v1/expedientes/1")
                            .header("Authorization", "Bearer " + TOKEN_INVALIDO))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(401));

            verifyNoInteractions(expedienteService, depositoService, beneficiarioService,
                    asociacionService, solicitudCambioService);
        }
    }

    @Nested
    @DisplayName("2. ExpedienteController — Permisos DEPOSITO_REGISTRAR y EXPEDIENTE_CONSULTAR")
    class ExpedienteControllerRbacTests {

        @Test
        @DisplayName("ADMINISTRADOR recibe HTTP 403 en POST, PUT y GET de expedientes (retiro §2.1)")
        void administradorRejectedEverywhereWith403() throws Exception {
            stubAdministrador();

            mockMvc.perform(post("/api/v1/expedientes")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validExpedienteJson()))
                    .andExpect(status().isForbidden());

            mockMvc.perform(put("/api/v1/expedientes/1")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validActualizarExpedienteJson()))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/expedientes/1")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/expedientes/numero/00347-2024-0-AYAC-JR-FA-01")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(expedienteService);
        }

        @Test
        @DisplayName("PERSONAL_JUDICIAL con DEPOSITO_REGISTRAR y EXPEDIENTE_CONSULTAR accede a CRUD y consultas")
        void personalJudicialAllowed() throws Exception {
            stubPersonalJudicial();

            mockMvc.perform(post("/api/v1/expedientes")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validExpedienteJson()))
                    .andExpect(status().isCreated());

            mockMvc.perform(put("/api/v1/expedientes/1")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validActualizarExpedienteJson()))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/api/v1/expedientes/1")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/api/v1/expedientes/numero/00347-2024-0-AYAC-JR-FA-01")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("PERSONAL_VALIDADOR consulta expedientes con EXPEDIENTE_CONSULTAR (200) pero no puede crear ni actualizar (403)")
        void personalValidadorReadAllowedWriteForbidden() throws Exception {
            stubPersonalValidador();

            mockMvc.perform(get("/api/v1/expedientes/1")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/api/v1/expedientes/numero/00347-2024-0-AYAC-JR-FA-01")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isOk());

            mockMvc.perform(post("/api/v1/expedientes")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validExpedienteJson()))
                    .andExpect(status().isForbidden());

            mockMvc.perform(put("/api/v1/expedientes/1")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validActualizarExpedienteJson()))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("GET /api/v1/expedientes exige permiso EXPEDIENTE_CONSULTAR incluso si el usuario posee rol PERSONAL_JUDICIAL")
        void missingExpedienteConsultarAuthorityReturns403EvenWithJudicialRole() throws Exception {
            stubToken(
                    TOKEN_JUDICIAL_SIN_CONSULTA_EXP,
                    "jperez",
                    List.of("PERSONAL_JUDICIAL"),
                    List.of("DEPOSITO_REGISTRAR")
            );

            mockMvc.perform(get("/api/v1/expedientes/1")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL_SIN_CONSULTA_EXP))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/expedientes/numero/00347-2024-0-AYAC-JR-FA-01")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL_SIN_CONSULTA_EXP))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(expedienteService);
        }
    }

    @Nested
    @DisplayName("3. DepositoController — Permisos DEPOSITO_REGISTRAR y DEPOSITO_VALIDAR")
    class DepositoControllerRbacTests {

        @Test
        @DisplayName("ADMINISTRADOR recibe HTTP 403 en todos los endpoints de depósitos")
        void administradorForbiddenOnAllDepositoEndpoints() throws Exception {
            stubAdministrador();

            mockMvc.perform(post("/api/v1/depositos")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validDepositoJson()))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/depositos/1")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/depositos/1/version-vigente")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/depositos/1/versiones")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/depositos/1/versiones")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validNuevaVersionJson()))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(depositoService);
        }

        @Test
        @DisplayName("PERSONAL_JUDICIAL: alta directa POST /depositos y POST /versiones legado responden 410 Gone (con o sin body) sin ejecutar servicio; lecturas 200")
        void registrarVsValidadorMatrix() throws Exception {
            stubPersonalJudicial();
            stubPersonalValidador();

            // TASK-77F (P0-1): alta directa retirada -> 410 Gone RFC 7807, sin invocar DepositoService
            mockMvc.perform(post("/api/v1/depositos")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validDepositoJson()))
                    .andExpect(status().isGone())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(410))
                    .andExpect(jsonPath("$.title").value("Endpoint retirado"))
                    .andExpect(jsonPath("$.type").value("https://pj.ayacucho.gob.pe/errors/endpoint-deprecated"))
                    .andExpect(jsonPath("$.instance").value("/api/v1/depositos"))
                    .andExpect(jsonPath("$.mensaje").value(org.hamcrest.Matchers.containsString("ALTA_DEPOSITO")));

            mockMvc.perform(post("/api/v1/depositos")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                    .andExpect(status().isGone())
                    .andExpect(jsonPath("$.status").value(410));

            verify(depositoService, org.mockito.Mockito.never()).registrar(any(), any(), any());

            // POST /api/v1/depositos/{id}/versiones retirado -> 410 Gone con body y sin body
            mockMvc.perform(post("/api/v1/depositos/1/versiones")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validNuevaVersionJson()))
                    .andExpect(status().isGone())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(410))
                    .andExpect(jsonPath("$.title").value("Endpoint retirado"))
                    .andExpect(jsonPath("$.type").value("https://pj.ayacucho.gob.pe/errors/endpoint-deprecated"));

            mockMvc.perform(post("/api/v1/depositos/1/versiones")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                    .andExpect(status().isGone())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(410));

            verify(depositoService, org.mockito.Mockito.never()).crearNuevaVersion(any(), any(), any(), any());

            mockMvc.perform(post("/api/v1/depositos")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validDepositoJson()))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/depositos/1/versiones")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validNuevaVersionJson()))
                    .andExpect(status().isForbidden());

            for (String token : List.of(TOKEN_JUDICIAL, TOKEN_VALIDADOR)) {
                mockMvc.perform(get("/api/v1/depositos/1").header("Authorization", "Bearer " + token))
                        .andExpect(status().isOk());
                mockMvc.perform(get("/api/v1/depositos/1/version-vigente").header("Authorization", "Bearer " + token))
                        .andExpect(status().isOk());
                mockMvc.perform(get("/api/v1/depositos/1/versiones").header("Authorization", "Bearer " + token))
                        .andExpect(status().isOk());
            }
        }

        @Test
        @DisplayName("GET /api/v1/depositos/{id}/versiones responde 404 RFC 7807 cuando el depósito no existe")
        void consultarVersiones_idInexistente_retorna404Rfc7807() throws Exception {
            stubPersonalJudicial();
            stubPersonalValidador();
            when(depositoService.consultarTodasVersiones(999L))
                    .thenThrow(new DepositoNotFoundException(999L));

            for (String token : List.of(TOKEN_JUDICIAL, TOKEN_VALIDADOR)) {
                mockMvc.perform(get("/api/v1/depositos/999/versiones")
                                .header("Authorization", "Bearer " + token))
                        .andExpect(status().isNotFound())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(jsonPath("$.status").value(404))
                        .andExpect(jsonPath("$.title").value("Recurso no encontrado"))
                        .andExpect(jsonPath("$.type").value("https://pj.ayacucho.gob.pe/errors/not-found"))
                        .andExpect(jsonPath("$.detail").value("Depósito judicial no encontrado con id: 999"))
                        .andExpect(jsonPath("$.mensaje").value("Depósito judicial no encontrado con id: 999"))
                        .andExpect(jsonPath("$.instance").value("/api/v1/depositos/999/versiones"));
            }
        }

        @Test
        @DisplayName("GET /api/v1/depositos/{id}/versiones responde 200 con lista ordenada para DEPOSITO_REGISTRAR y DEPOSITO_VALIDAR, y 403 sin permiso")
        void consultarVersiones_idValido_retornaListaYConservaRbac() throws Exception {
            stubPersonalJudicial();
            stubPersonalValidador();
            stubAdministrador();
            stubToken(
                    "token.sin.permiso.deposito",
                    "solo_exp",
                    List.of("PERSONAL_JUDICIAL"),
                    List.of("EXPEDIENTE_CONSULTAR")
            );

            Instant t0 = Instant.parse("2026-11-26T08:00:00Z");
            List<DepositoVersionResponse> versiones = List.of(
                    new DepositoVersionResponse(
                            20L, 1L, "DEP-2026-0001", "Juan Depositante SAC", "PEN",
                            new BigDecimal("1800.00"), "Juzgado de Paz", "Sec. Quispe",
                            "Ana Demandante", "Luis Demandado", "Pensión", null, true, t0
                    ),
                    new DepositoVersionResponse(
                            10L, 1L, "DEP-2026-0001", "Juan Depositante", "PEN",
                            new BigDecimal("1500.00"), "Juzgado de Paz", "Sec. Quispe",
                            "Ana Demandante", "Luis Demandado", "Pensión", null, false, t0
                    )
            );
            when(depositoService.consultarTodasVersiones(1L)).thenReturn(versiones);

            for (String token : List.of(TOKEN_JUDICIAL, TOKEN_VALIDADOR)) {
                mockMvc.perform(get("/api/v1/depositos/1/versiones")
                                .header("Authorization", "Bearer " + token))
                        .andExpect(status().isOk())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                        .andExpect(jsonPath("$.length()").value(2))
                        .andExpect(jsonPath("$[0].idVersion").value(20))
                        .andExpect(jsonPath("$[0].esVigente").value(true))
                        .andExpect(jsonPath("$[1].idVersion").value(10))
                        .andExpect(jsonPath("$[1].esVigente").value(false));
            }

            mockMvc.perform(get("/api/v1/depositos/1/versiones")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/depositos/1/versiones")
                            .header("Authorization", "Bearer token.sin.permiso.deposito"))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("4. BeneficiarioController — Permisos DEPOSITO_REGISTRAR y DEPOSITO_VALIDAR")
    class BeneficiarioControllerRbacTests {

        @Test
        @DisplayName("ADMINISTRADOR recibe HTTP 403 en alta y consulta de beneficiarios")
        void administradorForbiddenOnBeneficiarios() throws Exception {
            stubAdministrador();

            mockMvc.perform(post("/api/v1/beneficiarios")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validBeneficiarioJson()))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/beneficiarios/1")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(beneficiarioService);
        }

        @Test
        @DisplayName("PERSONAL_JUDICIAL registra y consulta; PERSONAL_VALIDADOR consulta (200) y recibe 403 en registro")
        void registrarAndValidadorMatrix() throws Exception {
            stubPersonalJudicial();
            stubPersonalValidador();

            mockMvc.perform(post("/api/v1/beneficiarios")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validBeneficiarioJson()))
                    .andExpect(status().isCreated());

            mockMvc.perform(post("/api/v1/beneficiarios")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validBeneficiarioJson()))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/beneficiarios/1")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/api/v1/beneficiarios/1")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isOk());
        }
    }

    @Nested
    @DisplayName("5. AsociacionController — Autorización granular cuatro ojos y retiro de ADMINISTRADOR")
    class AsociacionControllerRbacTests {

        @Test
        @DisplayName("ADMINISTRADOR recibe HTTP 403 en absolutamente todos los endpoints de asociaciones incluyendo /revocar")
        void administradorForbiddenEverywhereIncludingRevocar() throws Exception {
            stubAdministrador();

            mockMvc.perform(post("/api/v1/asociaciones")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validAsociacionJson()))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/asociaciones/5/desvincular")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "Fin vínculo"))))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/asociaciones/5/solicitudes-revocacion")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "Solicitud"))))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/asociaciones/5/solicitudes-revocacion/1/subsanar")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("respuesta", "Subsanación"))))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/asociaciones/5/revocar")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "Revocación excepcional"))))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/asociaciones/5")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/asociaciones/expediente/1")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/asociaciones/historial")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .param("idBeneficiario", "1")
                            .param("idExpediente", "1"))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(asociacionService, solicitudCambioService);
        }

        @Test
        @DisplayName("PERSONAL_JUDICIAL solicita revocación (201) y consulta (200); /revocar directo devuelve 410 Gone sin mutar")
        void personalJudicialRequestsRevocationAndDeprecatedRevocarIsBlocked() throws Exception {
            stubPersonalJudicial();

            mockMvc.perform(post("/api/v1/asociaciones")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validAsociacionJson()))
                    .andExpect(status().isCreated());

            mockMvc.perform(post("/api/v1/asociaciones/5/desvincular")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "Fin vínculo"))))
                    .andExpect(status().isOk());

            mockMvc.perform(post("/api/v1/asociaciones/5/solicitudes-revocacion")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "Mandato revocado"))))
                    .andExpect(status().isCreated());

            mockMvc.perform(post("/api/v1/asociaciones/5/solicitudes-revocacion/1/subsanar")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("respuesta", "Observación subsanada"))))
                    .andExpect(status().isOk());

            // Regla documento sustento: presentaDocumento=true sin hash -> 400 RFC 7807
            mockMvc.perform(post("/api/v1/asociaciones/5/solicitudes-revocacion/1/subsanar")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                "respuesta", "Adjunto resolución",
                                "presentaDocumento", true))))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

            mockMvc.perform(post("/api/v1/asociaciones/5/revocar")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "Intento directo"))))
                    .andExpect(status().isGone())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(410));

            verify(solicitudCambioService).solicitarRevocacionAsociacion(any(), any(), any(), any());
        }

        @Test
        @DisplayName("PERSONAL_VALIDADOR consulta asociaciones (200) y recibe 403 al solicitar revocación, desvincular o usar /revocar")
        void personalValidadorConsultsAndCannotSolicitOrUnlink() throws Exception {
            stubPersonalJudicial();
            stubPersonalValidador();

            for (String token : List.of(TOKEN_JUDICIAL, TOKEN_VALIDADOR)) {
                mockMvc.perform(get("/api/v1/asociaciones/historial")
                                .header("Authorization", "Bearer " + token)
                                .param("idBeneficiario", "1")
                                .param("idExpediente", "1"))
                        .andExpect(status().isOk());

                mockMvc.perform(get("/api/v1/asociaciones/5")
                                .header("Authorization", "Bearer " + token))
                        .andExpect(status().isOk());

                mockMvc.perform(get("/api/v1/asociaciones/expediente/1")
                                .header("Authorization", "Bearer " + token))
                        .andExpect(status().isOk());
            }

            mockMvc.perform(post("/api/v1/asociaciones")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validAsociacionJson()))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/asociaciones/5/desvincular")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "Fin vínculo"))))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/asociaciones/5/solicitudes-revocacion")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "Sin permiso de solicitud"))))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/asociaciones/5/solicitudes-revocacion/1/subsanar")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("respuesta", "Validador no subsana"))))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/asociaciones/5/revocar")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "No permitido"))))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("6. SolicitudCambioController — Separación estricta DEPOSITO_REGISTRAR vs DEPOSITO_VALIDAR")
    class SolicitudCambioControllerRbacTests {

        @Test
        @DisplayName("TASK-77G: GET /{id} entrega la revisión con números de negocio y DNI enmascarado; sin autoridad -> 403/401")
        void revisionSolicitud_serializaDatosDeRevisionYRespetaPermisos() throws Exception {
            stubPersonalValidador();
            stubAdministrador();
            org.mockito.Mockito.reset(solicitudCambioService);
            SolicitudCambioResponse revision = new SolicitudCambioResponse(
                    310L, 710L, 20L, null, UUID.randomUUID(), null, TipoCambio.MODIFICACION_DEPOSITO,
                    "{\"organoJurisdiccional\":\"2do Juzgado\",\"motivoCambio\":\"Cambio\"}", EstadoSolicitud.PENDIENTE,
                    Instant.parse("2026-11-26T09:00:00Z"), null, null, null, null, null, null, null, null, null, 1, List.of(),
                    "00100-2026-0-AYAC-JR-FA-01", "DEP-2026-0710", "{\"organoJurisdiccional\":\"1er Juzgado\"}",
                    Boolean.TRUE, "Ana Rojas", "****6677");
            when(solicitudCambioService.buscarPorId(eq(310L), any())).thenReturn(revision);

            mockMvc.perform(get("/api/v1/solicitudes-cambio/310").header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.numeroExpediente").value("00100-2026-0-AYAC-JR-FA-01"))
                    .andExpect(jsonPath("$.numeroDeposito").value("DEP-2026-0710"))
                    .andExpect(jsonPath("$.datosAnteriores").value("{\"organoJurisdiccional\":\"1er Juzgado\"}"))
                    .andExpect(jsonPath("$.versionBaseVigente").value(true))
                    .andExpect(jsonPath("$.beneficiarioDniEnmascarado").value("****6677"));

            mockMvc.perform(get("/api/v1/solicitudes-cambio/310").header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/solicitudes-cambio/310"))
                    .andExpect(status().isUnauthorized());
            verify(solicitudCambioService, org.mockito.Mockito.times(1)).buscarPorId(eq(310L), any());
            org.mockito.Mockito.reset(solicitudCambioService);
        }

        @Test
        @DisplayName("TASK-77G: POST /{id}/aprobar ignora cualquier cuerpo enviado; solo se aprueban los datos persistidos")
        void aprobar_ignoraDatosEnviadosDesdeElNavegador() throws Exception {
            stubPersonalValidador();
            org.mockito.Mockito.reset(solicitudCambioService);
            SolicitudCambioResponse aprobada = new SolicitudCambioResponse(
                    311L, 711L, 20L, null, UUID.randomUUID(), UUID.randomUUID(), TipoCambio.ALTA_DEPOSITO,
                    "{\"numeroDeposito\":\"DEP-2026-0311\",\"monto\":100.00}", EstadoSolicitud.APROBADA,
                    Instant.parse("2026-11-26T09:00:00Z"), Instant.parse("2026-11-26T09:05:00Z"), null);
            when(solicitudCambioService.aprobar(eq(311L), any(), any(), any())).thenReturn(aprobada);

            mockMvc.perform(post("/api/v1/solicitudes-cambio/311/aprobar")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"datosPropuestos\":\"{\\\"numeroDeposito\\\":\\\"DEP-MANIPULADO\\\",\\\"monto\\\":999999}\","
                                    + "\"idUsuarioRegistra\":\"00000000-0000-4000-8000-000000000000\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.datosPropuestos").value(org.hamcrest.Matchers.containsString("DEP-2026-0311")))
                    .andExpect(jsonPath("$.datosPropuestos").value(org.hamcrest.Matchers.not(
                            org.hamcrest.Matchers.containsString("DEP-MANIPULADO"))));

            // El servicio solo recibe el id de la ruta, la identidad del JWT, la IP y las autoridades.
            verify(solicitudCambioService).aprobar(eq(311L), any(UUID.class), any(), any());
            org.mockito.Mockito.verifyNoMoreInteractions(solicitudCambioService);
            org.mockito.Mockito.reset(solicitudCambioService);
        }

        @Test
        @DisplayName("TASK-77H: aprobar una ANULACION_DEPOSITO responde 422 con mensaje institucional; sin permiso, 403/401")
        void aprobarAnulacion_suspendidaResponde422YRespetaPermisos() throws Exception {
            stubPersonalValidador();
            org.mockito.Mockito.reset(solicitudCambioService);
            when(solicitudCambioService.aprobar(eq(312L), any(), any(), any())).thenThrow(
                    new pe.gob.pj.ayacucho.judicial.shared.exception.OperacionSuspendidaException(
                            pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService
                                    .MENSAJE_ANULACION_SUSPENDIDA));

            mockMvc.perform(post("/api/v1/solicitudes-cambio/312/aprobar")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(
                            "temporalmente suspendida")))
                    .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(
                            org.hamcrest.Matchers.containsString("Exception"))));
            verify(solicitudCambioService).aprobar(eq(312L), any(UUID.class), any(), any());

            // Este cambio no abre acceso: sin autoridad de validación ni token, el servicio no se invoca.
            org.mockito.Mockito.reset(solicitudCambioService);
            stubAdministrador();
            mockMvc.perform(post("/api/v1/solicitudes-cambio/312/aprobar")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/solicitudes-cambio/312/aprobar"))
                    .andExpect(status().isUnauthorized());
            org.mockito.Mockito.verifyNoInteractions(solicitudCambioService);
        }

        @Test
        @DisplayName("TASK-77J: registrar una ANULACION_DEPOSITO responde 422 con mensaje institucional; sin permiso, 403/401")
        void registrarAnulacion_suspendidoResponde422YRespetaPermisos() throws Exception {
            stubPersonalJudicial();
            org.mockito.Mockito.reset(solicitudCambioService);
            when(solicitudCambioService.registrar(any(), any(), any(), any())).thenThrow(
                    new pe.gob.pj.ayacucho.judicial.shared.exception.OperacionSuspendidaException(
                            pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService
                                    .MENSAJE_REGISTRO_ANULACION_SUSPENDIDO));
            String anulacion = "{\"idDeposito\":10,\"tipoCambio\":\"ANULACION_DEPOSITO\","
                    + "\"datosPropuestos\":\"{\\\"motivo\\\":\\\"Duplicidad\\\"}\"}";

            mockMvc.perform(post("/api/v1/solicitudes-cambio")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(anulacion))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(422))
                    .andExpect(jsonPath("$.detail").value(
                            pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService
                                    .MENSAJE_REGISTRO_ANULACION_SUSPENDIDO))
                    .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(
                            org.hamcrest.Matchers.containsString("Exception"))));
            verify(solicitudCambioService).registrar(any(), any(UUID.class), any(), any());

            // El bloqueo no abre acceso: sin autoridad de registro ni token, el servicio no se invoca.
            org.mockito.Mockito.reset(solicitudCambioService);
            stubAdministrador();
            mockMvc.perform(post("/api/v1/solicitudes-cambio")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(anulacion))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/solicitudes-cambio")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(anulacion))
                    .andExpect(status().isUnauthorized());
            org.mockito.Mockito.verifyNoInteractions(solicitudCambioService);
        }

        @Test
        @DisplayName("ADMINISTRADOR recibe HTTP 403 en todos los endpoints de solicitudes de cambio")
        void administradorForbiddenEverywhere() throws Exception {
            stubAdministrador();

            mockMvc.perform(post("/api/v1/solicitudes-cambio")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validSolicitudJson()))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/solicitudes-cambio/1")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/solicitudes-cambio/deposito/10")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/solicitudes-cambio/asociacion/5")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/solicitudes-cambio/1/actuaciones")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            for (String accion : List.of("aprobar", "observar", "rechazar")) {
                mockMvc.perform(post("/api/v1/solicitudes-cambio/1/" + accion)
                                .header("Authorization", "Bearer " + TOKEN_ADMIN)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"motivo\":\"N/A\"}"))
                        .andExpect(status().isForbidden());
            }

            verifyNoInteractions(solicitudCambioService);
        }

        @Test
        @DisplayName("PERSONAL_JUDICIAL registra y consulta detalle/historial (200/201) y recibe 403 en pendientes y validación")
        void personalJudicialMatrix() throws Exception {
            stubPersonalJudicial();

            mockMvc.perform(post("/api/v1/solicitudes-cambio")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validSolicitudJson()))
                    .andExpect(status().isCreated());

            mockMvc.perform(get("/api/v1/solicitudes-cambio/1")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/api/v1/solicitudes-cambio/deposito/10")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                    .andExpect(status().isForbidden());

            for (String accion : List.of("aprobar", "observar", "rechazar")) {
                mockMvc.perform(post("/api/v1/solicitudes-cambio/1/" + accion)
                                .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"motivo\":\"Intento autoaprobación\"}"))
                        .andExpect(status().isForbidden());
            }
        }

        @Test
        @DisplayName("PERSONAL_VALIDADOR lista pendientes paginados, consulta y ejecuta aprobar/observar/rechazar; recibe 403 al registrar solicitud")
        void personalValidadorMatrix() throws Exception {
            stubPersonalValidador();

            SolicitudCambioResponse sample = new SolicitudCambioResponse(
                    1L, null, 20L, 5L,
                    UUID.randomUUID(), null, TipoCambio.REVOCACION_ASOCIACION,
                    "{\"motivo\":\"Cese\"}", EstadoSolicitud.PENDIENTE,
                    Instant.parse("2026-11-25T10:00:00Z"), null, null
            );
            when(solicitudCambioService.listarPendientes(any(), anyInt(), anyInt(), any()))
                    .thenReturn(new PageResponse<>(List.of(sample), 0, 20, 1L, 1, true, true));

            mockMvc.perform(post("/api/v1/solicitudes-cambio")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validSolicitudJson()))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content").isArray())
                    .andExpect(jsonPath("$.content[0].idSolicitudCambio").value(1))
                    .andExpect(jsonPath("$.page").value(0))
                    .andExpect(jsonPath("$.size").value(20))
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.totalPages").value(1))
                    .andExpect(jsonPath("$.first").value(true))
                    .andExpect(jsonPath("$.last").value(true));

            verify(solicitudCambioService).listarPendientes(any(), eq(0), eq(20), isNull());

            mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                            .param("page", "1")
                            .param("size", "10")
                            .param("tipoCambio", "REVOCACION_ASOCIACION")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isOk());

            verify(solicitudCambioService).listarPendientes(any(), eq(1), eq(10), eq(TipoCambio.REVOCACION_ASOCIACION));

            mockMvc.perform(get("/api/v1/solicitudes-cambio/1")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/api/v1/solicitudes-cambio/deposito/10")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isOk());

            for (String accion : List.of("aprobar", "observar", "rechazar")) {
                mockMvc.perform(post("/api/v1/solicitudes-cambio/1/" + accion)
                                .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"motivo\":\"Validación revisada\"}"))
                        .andExpect(status().isOk());
            }

            // Historial por asociación y actuaciones visibles con ASOCIACION_CONSULTAR
            mockMvc.perform(get("/api/v1/solicitudes-cambio/asociacion/5")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/api/v1/solicitudes-cambio/1/actuaciones")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("Separación de authorities por dominio y respuestas RFC 7807 en errores de negocio")
        void domainAuthoritySegregationAndRfc7807BusinessErrors() throws Exception {
            stubToken("token.solo.deposito.val", "val_dep",
                    List.of("PERSONAL_VALIDADOR"), List.of("DEPOSITO_VALIDAR"));
            stubPersonalJudicial();
            stubPersonalValidador();

            // Quien solo tiene DEPOSITO_VALIDAR recibe 403 en consulta/validación exclusiva de asociaciones
            mockMvc.perform(get("/api/v1/solicitudes-cambio/asociacion/5")
                            .header("Authorization", "Bearer token.solo.deposito.val"))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

            when(solicitudCambioService.aprobar(any(), any(), any(), any()))
                    .thenThrow(new org.springframework.security.access.AccessDeniedException("Solo ASOCIACION_REVOCAR_VALIDAR"));
            mockMvc.perform(post("/api/v1/solicitudes-cambio/80/aprobar")
                            .header("Authorization", "Bearer token.solo.deposito.val"))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(403));

            // Quien solo tiene DEPOSITO_VALIDAR recibe 403 si intenta filtrar pendientes por REVOCACION_ASOCIACION
            when(solicitudCambioService.listarPendientes(any(), anyInt(), anyInt(), eq(TipoCambio.REVOCACION_ASOCIACION)))
                    .thenThrow(new org.springframework.security.access.AccessDeniedException("No tiene permiso para filtrar por tipoCambio=REVOCACION_ASOCIACION"));
            mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                            .param("tipoCambio", "REVOCACION_ASOCIACION")
                            .header("Authorization", "Bearer token.solo.deposito.val"))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(403));

            // 400 Bean Validation RFC 7807 al enviar motivo vacío
            mockMvc.perform(post("/api/v1/asociaciones/5/solicitudes-revocacion")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"motivo\":\"   \"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.errores").isArray());

            // 400 JSON malformado sin 500
            mockMvc.perform(post("/api/v1/asociaciones/5/solicitudes-revocacion")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{json-invalido"))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(400));

            // 404 RFC 7807 en asociación inexistente
            when(asociacionService.buscarPorId(999L))
                    .thenThrow(new pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionNotFoundException(999L));
            mockMvc.perform(get("/api/v1/asociaciones/999")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.detail").isNotEmpty());

            // 409 RFC 7807 por solicitud abierta duplicada
            when(solicitudCambioService.solicitarRevocacionAsociacion(any(), any(), any(), any()))
                    .thenThrow(new pe.gob.pj.ayacucho.judicial.shared.exception.SolicitudDuplicadaException(5L));
            mockMvc.perform(post("/api/v1/asociaciones/5/solicitudes-revocacion")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"motivo\":\"Duplicada\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(409));

            // 422 RFC 7807 por autoaprobación cuatro ojos
            org.mockito.Mockito.reset(solicitudCambioService);
            when(solicitudCambioService.aprobar(any(), any(), any(), any()))
                    .thenThrow(new pe.gob.pj.ayacucho.judicial.shared.exception.AutoaprobacionException());
            mockMvc.perform(post("/api/v1/solicitudes-cambio/80/aprobar")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(422));
        }

        @Test
        @DisplayName("Parámetros de paginación o tipoCambio inválidos retornan HTTP 400 RFC 7807 sin filtrar detalles internos")
        void invalidPaginationParamsReturnHttp400ProblemDetailWithoutLeakingDetails() throws Exception {
            stubPersonalValidador();
            org.mockito.Mockito.reset(solicitudCambioService);

            List<Map.Entry<String, String>> invalidCases = List.of(
                    Map.entry("page=abc", "?page=abc"),
                    Map.entry("page=-1", "?page=-1"),
                    Map.entry("size=0", "?size=0"),
                    Map.entry("size=-1", "?size=-1"),
                    Map.entry("size=101", "?size=101"),
                    Map.entry("tipoCambio=INVALIDO", "?tipoCambio=INVALIDO")
            );

            for (Map.Entry<String, String> caso : invalidCases) {
                MvcResult result = mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes" + caso.getValue())
                                .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                        .andExpect(status().isBadRequest())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(jsonPath("$.status").value(400))
                        .andExpect(jsonPath("$.title").isNotEmpty())
                        .andExpect(jsonPath("$.detail").isNotEmpty())
                        .andExpect(jsonPath("$.errores").isArray())
                        .andReturn();

                String body = result.getResponse().getContentAsString();
                assertThat(body)
                        .as("La respuesta 400 para %s no debe exponer detalles internos", caso.getKey())
                        .doesNotContain("pe.gob.pj")
                        .doesNotContain("Exception")
                        .doesNotContain("TipoCambio")
                        .doesNotContain("NumberFormatException")
                        .doesNotContain("listarPendientes")
                        .doesNotContain("at org.")
                        .doesNotContain("SELECT ");
            }

            verifyNoInteractions(solicitudCambioService);
        }

        @Test
        @DisplayName("TASK-JUD-DEP-03: POST /api/v1/solicitudes-cambio retorna 400, 409 y 422 RFC 7807 sin filtrar SQL ni ampliar permisos")
        void registrarSolicitudDeposito_validacionConflictoYRfc7807() throws Exception {
            stubPersonalJudicial();
            stubPersonalValidador();
            stubAdministrador();
            org.mockito.Mockito.reset(solicitudCambioService);

            // 1. 400 Bean Validation (datosPropuestos en blanco)
            mockMvc.perform(post("/api/v1/solicitudes-cambio")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"idDeposito\":10,\"tipoCambio\":\"ANULACION_DEPOSITO\",\"datosPropuestos\":\"   \"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.errores").isArray());

            // 2. 422 Regla de negocio / esquema inválido en datosPropuestos
            when(solicitudCambioService.registrar(any(), any(), any(), any()))
                    .thenThrow(new IllegalArgumentException("Propiedad no permitida en datosPropuestos para MODIFICACION_DEPOSITO: campoExtra"));
            mockMvc.perform(post("/api/v1/solicitudes-cambio")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validSolicitudJson()))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(422))
                    .andExpect(jsonPath("$.detail").value("Propiedad no permitida en datosPropuestos para MODIFICACION_DEPOSITO: campoExtra"));

            // 3. 409 Conflict por solicitud abierta duplicada (sin filtrar SQL interno)
            org.mockito.Mockito.reset(solicitudCambioService);
            when(solicitudCambioService.registrar(any(), any(), any(), any()))
                    .thenThrow(new org.springframework.dao.DataIntegrityViolationException(
                            "could not execute statement",
                            new RuntimeException("ERROR: duplicate key value violates unique constraint \"uq_solicitud_deposito_abierta\"")));
            MvcResult conflictRes = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validSolicitudJson()))
                    .andExpect(status().isConflict())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.title").value("Conflicto de integridad"))
                    .andReturn();

            String conflictBody = conflictRes.getResponse().getContentAsString();
            assertThat(conflictBody)
                    .doesNotContain("could not execute statement")
                    .doesNotContain("uq_solicitud_deposito_abierta")
                    .doesNotContain("SELECT ");

            // 4. ADMINISTRADOR y PERSONAL_VALIDADOR siguen bloqueados con 403
            mockMvc.perform(post("/api/v1/solicitudes-cambio")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validSolicitudJson()))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/solicitudes-cambio")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validSolicitudJson()))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("TASK-JUD-DEP-04: POST /api/v1/solicitudes-cambio/{id}/aprobar valida RBAC, cuatro ojos, 200 con idDeposito y 409 sin fuga SQL")
        void aprobarAltaDeposito_rbacCuatroOjosYConflicto409Rfc7807() throws Exception {
            stubPersonalJudicial();
            stubPersonalValidador();
            stubAdministrador();
            stubToken("token.solo.rev.val", "val_rev",
                    List.of("PERSONAL_VALIDADOR"), List.of("ASOCIACION_REVOCAR_VALIDAR"));
            org.mockito.Mockito.reset(solicitudCambioService);

            // 1. Sin autenticación -> 401
            mockMvc.perform(post("/api/v1/solicitudes-cambio/300/aprobar"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

            // 2. Usuario autorizado con DEPOSITO_VALIDAR -> 200 con idDeposito
            SolicitudCambioResponse aprobada = new SolicitudCambioResponse(
                    300L, 700L, 20L, null,
                    UUID.randomUUID(), UUID.randomUUID(), TipoCambio.ALTA_DEPOSITO,
                    "{\"numeroDeposito\":\"DEP-2026-0300\"}", EstadoSolicitud.APROBADA,
                    Instant.parse("2026-11-26T09:00:00Z"), Instant.parse("2026-11-26T09:05:00Z"), null
            );
            when(solicitudCambioService.aprobar(eq(300L), any(), any(), any())).thenReturn(aprobada);

            mockMvc.perform(post("/api/v1/solicitudes-cambio/300/aprobar")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.estadoSolicitud").value("APROBADA"))
                    .andExpect(jsonPath("$.idDeposito").value(700))
                    .andExpect(jsonPath("$.tipoCambio").value("ALTA_DEPOSITO"));

            // 3. Sin DEPOSITO_VALIDAR (PERSONAL_JUDICIAL, ADMINISTRADOR, solo ASOCIACION_REVOCAR_VALIDAR) -> 403
            mockMvc.perform(post("/api/v1/solicitudes-cambio/300/aprobar")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/solicitudes-cambio/300/aprobar")
                            .header("Authorization", "Bearer " + TOKEN_ADMIN))
                    .andExpect(status().isForbidden());

            org.mockito.Mockito.reset(solicitudCambioService);
            when(solicitudCambioService.aprobar(eq(300L), any(), any(), any()))
                    .thenThrow(new org.springframework.security.access.AccessDeniedException("Requiere DEPOSITO_VALIDAR"));
            mockMvc.perform(post("/api/v1/solicitudes-cambio/300/aprobar")
                            .header("Authorization", "Bearer token.solo.rev.val"))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

            // 4. Autoaprobación por solicitante -> 422 RFC 7807
            org.mockito.Mockito.reset(solicitudCambioService);
            when(solicitudCambioService.aprobar(eq(300L), any(), any(), any()))
                    .thenThrow(new pe.gob.pj.ayacucho.judicial.shared.exception.AutoaprobacionException());
            mockMvc.perform(post("/api/v1/solicitudes-cambio/300/aprobar")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(422));

            // 5. Conflicto de número de depósito -> 409 RFC 7807 sin SQL ni constraints internos
            org.mockito.Mockito.reset(solicitudCambioService);
            when(solicitudCambioService.aprobar(eq(300L), any(), any(), any()))
                    .thenThrow(new org.springframework.dao.DataIntegrityViolationException(
                            "could not execute statement",
                            new RuntimeException("ERROR: duplicate key value violates unique constraint \"deposito_judicial_numero_deposito_key\"")));

            MvcResult conflictRes = mockMvc.perform(post("/api/v1/solicitudes-cambio/300/aprobar")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                    .andExpect(status().isConflict())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.detail").value("Ya existe un depósito registrado con el número indicado."))
                    .andReturn();

            String conflictBody = conflictRes.getResponse().getContentAsString();
            assertThat(conflictBody)
                    .doesNotContain("could not execute statement")
                    .doesNotContain("deposito_judicial_numero_deposito_key")
                    .doesNotContain("ERROR:")
                    .doesNotContain("SELECT ");
        }
    }
}
