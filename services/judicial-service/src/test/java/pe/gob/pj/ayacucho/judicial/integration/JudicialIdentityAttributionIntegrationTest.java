package pe.gob.pj.ayacucho.judicial.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import pe.gob.pj.ayacucho.judicial.beneficiary.controller.AsociacionController;
import pe.gob.pj.ayacucho.judicial.beneficiary.controller.BeneficiarioController;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.AsociacionResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.BeneficiarioResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.CrearAsociacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.RegistrarBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.AsociacionService;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.BeneficiarioService;
import pe.gob.pj.ayacucho.judicial.change_request.controller.SolicitudCambioController;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
import pe.gob.pj.ayacucho.judicial.deposit.controller.DepositoController;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.dto.DepositoResponse;
import pe.gob.pj.ayacucho.judicial.deposit.dto.DepositoVersionResponse;
import pe.gob.pj.ayacucho.judicial.deposit.dto.NuevaVersionDepositoRequest;
import pe.gob.pj.ayacucho.judicial.deposit.dto.RegistrarDepositoRequest;
import pe.gob.pj.ayacucho.judicial.deposit.service.DepositoService;
import pe.gob.pj.ayacucho.judicial.expediente.controller.ExpedienteController;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ActualizarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.expediente.dto.RegistrarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.service.ExpedienteService;
import pe.gob.pj.ayacucho.judicial.security.JudicialUserPrincipal;
import pe.gob.pj.ayacucho.judicial.shared.exception.GlobalExceptionHandler;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Suite de integración de identidad para verificar que los controladores de Judicial Service
 * atribuyen con exactitud el UUID del usuario autenticado, eliminando conversiones manuales,
 * colapsos HTTP 500 y fallbacks a UUIDs ficticios (TASK-INT-02).
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("JudicialIdentityAttributionIntegrationTest — Verificación Integral de Identidad y Atribución UUID")
class JudicialIdentityAttributionIntegrationTest {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Mock private ExpedienteService expedienteService;
    @Mock private DepositoService depositoService;
    @Mock private BeneficiarioService beneficiarioService;
    @Mock private AsociacionService asociacionService;
    @Mock private SolicitudCambioService solicitudService;

    private MockMvc mockMvcExpediente;
    private MockMvc mockMvcDeposito;
    private MockMvc mockMvcBeneficiario;
    private MockMvc mockMvcAsociacion;
    private MockMvc mockMvcSolicitud;

    private final UUID userUuid = UUID.fromString("a1b2c3d4-e5f6-7a8b-9c0d-1e2f3a4b5c6d");
    private final String alphanumericUsername = "carlos.mendoza";

    private Authentication authenticatedToken;

    @BeforeEach
    void setUp() {
        GlobalExceptionHandler exceptionHandler = new GlobalExceptionHandler();

        mockMvcExpediente = MockMvcBuilders.standaloneSetup(new ExpedienteController(expedienteService))
                .setControllerAdvice(exceptionHandler).build();
        mockMvcDeposito = MockMvcBuilders.standaloneSetup(new DepositoController(depositoService))
                .setControllerAdvice(exceptionHandler).build();
        mockMvcBeneficiario = MockMvcBuilders.standaloneSetup(new BeneficiarioController(beneficiarioService))
                .setControllerAdvice(exceptionHandler).build();
        mockMvcAsociacion = MockMvcBuilders.standaloneSetup(new AsociacionController(asociacionService, solicitudService))
                .setControllerAdvice(exceptionHandler).build();
        mockMvcSolicitud = MockMvcBuilders.standaloneSetup(new SolicitudCambioController(solicitudService))
                .setControllerAdvice(exceptionHandler).build();

        JudicialUserPrincipal principal = new JudicialUserPrincipal(userUuid, alphanumericUsername);
        authenticatedToken = new UsernamePasswordAuthenticationToken(
                principal,
                null,
                List.of(
                        new SimpleGrantedAuthority("ROLE_PERSONAL_JUDICIAL"),
                        new SimpleGrantedAuthority("ROLE_PERSONAL_VALIDADOR"),
                        new SimpleGrantedAuthority("ROLE_ADMINISTRADOR"),
                        new SimpleGrantedAuthority("DEPOSITO_REGISTRAR"),
                        new SimpleGrantedAuthority("DEPOSITO_VALIDAR"),
                        new SimpleGrantedAuthority("ASOCIACION_REVOCAR_SOLICITAR"),
                        new SimpleGrantedAuthority("ASOCIACION_REVOCAR_VALIDAR")
                )
        );
    }

    @Nested
    @DisplayName("1. ExpedienteController — Atribución UUID sin fallback ficticio")
    class ExpedienteControllerIdentityTests {

        @Test
        @DisplayName("POST /api/v1/expedientes atribuye el UUID exacto del usuario autenticado (no 0000...)")
        void registrarExpediente_atribuyeUuidReal() throws Exception {
            RegistrarExpedienteRequest req = new RegistrarExpedienteRequest(
                    "00123-2026-0-AYAC-JR-FA-01", 2026, "AYAC", "JR", "FA", "01", "ALIMENTOS", "Dr. ALVAREZ", "Sra. PEREZ"
            );
            ExpedienteResponse resp = new ExpedienteResponse(
                    10L, "00123-2026-0-AYAC-JR-FA-01", 2026, "AYAC", "JR", "FA", "01",
                    "EN_TRAMITE", "ALIMENTOS", "Dr. ALVAREZ", "Sra. PEREZ", Instant.now(), Instant.now(), 1L
            );

            when(expedienteService.registrar(any(), eq(userUuid), any())).thenReturn(resp);

            mockMvcExpediente.perform(post("/api/v1/expedientes")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req))
                            .principal(authenticatedToken))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.idExpediente").value(10L));

            ArgumentCaptor<UUID> uuidCaptor = ArgumentCaptor.forClass(UUID.class);
            verify(expedienteService).registrar(any(), uuidCaptor.capture(), any());
            assertThat(uuidCaptor.getValue()).isEqualTo(userUuid);
            assertThat(uuidCaptor.getValue()).isNotEqualTo(UUID.fromString("00000000-0000-0000-0000-000000000000"));
        }

        @Test
        @DisplayName("PUT /api/v1/expedientes/{id} atribuye el UUID exacto al actualizar")
        void actualizarExpediente_atribuyeUuidReal() throws Exception {
            ActualizarExpedienteRequest req = new ActualizarExpedienteRequest("EN_EJECUCION", "CIVIL", null, null);
            ExpedienteResponse resp = new ExpedienteResponse(
                    10L, "00123-2026-0-AYAC-JR-FA-01", 2026, "AYAC", "JR", "FA", "01",
                    "EN_EJECUCION", "CIVIL", "Dr. ALVAREZ", "Sra. PEREZ", Instant.now(), Instant.now(), 2L
            );

            when(expedienteService.actualizar(eq(10L), any(), eq(userUuid), any())).thenReturn(resp);

            mockMvcExpediente.perform(put("/api/v1/expedientes/10")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req))
                            .principal(authenticatedToken))
                    .andExpect(status().isOk());

            verify(expedienteService).actualizar(eq(10L), any(), eq(userUuid), any());
        }
    }

    @Nested
    @DisplayName("2. DepositoController — Sin colapso HTTP 500 por username alfanumérico")
    class DepositoControllerIdentityTests {

        @Test
        @DisplayName("POST /api/v1/depositos no falla con 500 y pasa el UUID exacto al servicio")
        void registrarDeposito_noColapsaYAtribuyeUuid() throws Exception {
            RegistrarDepositoRequest req = new RegistrarDepositoRequest(
                    10L, null, "DEP-2026-0001", "Banco de la Nación", "PEN", new BigDecimal("1500.00"),
                    Instant.now(), "1° Juzgado de Paz Letrado", "Sec. Flores",
                    "Demandante Corp", "Demandado SAC", "Pago de costas"
            );
            DepositoResponse resp = new DepositoResponse(
                    100L, 10L, null, "DEP-2026-0001", "Banco de la Nación", "PEN", new BigDecimal("1500.00"),
                    EstadoDeposito.PENDIENTE_PROVEIDO, Instant.now(), 1L, Instant.now(), null
            );

            when(depositoService.registrar(any(), eq(userUuid), any())).thenReturn(resp);

            mockMvcDeposito.perform(post("/api/v1/depositos")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req))
                            .principal(authenticatedToken))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.idDeposito").value(100L));

            ArgumentCaptor<UUID> captor = ArgumentCaptor.forClass(UUID.class);
            verify(depositoService).registrar(any(), captor.capture(), any());
            assertThat(captor.getValue()).isEqualTo(userUuid);
        }

        @Test
        @DisplayName("POST /api/v1/depositos/{id}/versiones no falla con 500 y pasa el UUID exacto")
        void nuevaVersionDeposito_noColapsaYAtribuyeUuid() throws Exception {
            NuevaVersionDepositoRequest req = new NuevaVersionDepositoRequest(
                    "1° Juzgado", "Sec. Flores", "Demandante", "Demandado", "Depositante SAC",
                    new BigDecimal("2000.00"), "PEN", "Motivo", "Actualización por resolución"
            );
            DepositoVersionResponse resp = new DepositoVersionResponse(
                    50L, 100L, "DEP-2026-0001", "Depositante SAC", "PEN", new BigDecimal("2000.00"),
                    "1° Juzgado", "Sec. Flores", "Demandante", "Demandado", "Motivo", UUID.randomUUID(), true, Instant.now()
            );

            when(depositoService.crearNuevaVersion(eq(100L), any(), eq(userUuid), any())).thenReturn(resp);

            mockMvcDeposito.perform(post("/api/v1/depositos/100/versiones")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req))
                            .principal(authenticatedToken))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.idVersion").value(50L));

            verify(depositoService).crearNuevaVersion(eq(100L), any(), eq(userUuid), any());
        }
    }

    @Nested
    @DisplayName("3. BeneficiarioController — Atribución UUID")
    class BeneficiarioControllerIdentityTests {

        @Test
        @DisplayName("POST /api/v1/beneficiarios atribuye correctamente el UUID")
        void registrarBeneficiario_atribuyeUuid() throws Exception {
            RegistrarBeneficiarioRequest req = new RegistrarBeneficiarioRequest(
                    "45678901", "Juana", "Quispe Mamani", "966123456", "juana@example.test", "Jr. Lima 123"
            );
            BeneficiarioResponse resp = new BeneficiarioResponse(
                    20L, userUuid, "45678901", "Juana", "Quispe Mamani", "966123456", "juana@example.test", "Jr. Lima 123", Instant.now()
            );

            when(beneficiarioService.registrar(any(), eq(userUuid), any())).thenReturn(resp);

            mockMvcBeneficiario.perform(post("/api/v1/beneficiarios")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req))
                            .principal(authenticatedToken))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.idBeneficiario").value(20L));

            verify(beneficiarioService).registrar(any(), eq(userUuid), any());
        }
    }

    @Nested
    @DisplayName("4. AsociacionController — Atribución UUID")
    class AsociacionControllerIdentityTests {

        @Test
        @DisplayName("Operaciones de asociar, desvincular y solicitar revocación cuatro ojos reciben UUID del usuario")
        void operacionesAsociacion_atribuyenUuid() throws Exception {
            CrearAsociacionRequest req = new CrearAsociacionRequest(20L, 10L, "DEMANDANTE", Instant.now(), null, "Vinculación inicial");
            AsociacionResponse resp = new AsociacionResponse(
                    1L, 20L, 10L, "DEMANDANTE", Instant.now(), null, EstadoAsociacion.ACTIVO, true, null, Instant.now()
            );
            SolicitudCambioResponse revocacionResp = new SolicitudCambioResponse(
                    55L, null, 10L, 1L, userUuid, null, TipoCambio.REVOCACION_ASOCIACION,
                    "{\"motivo\":\"Revocación judicial\"}", EstadoSolicitud.PENDIENTE, Instant.now(), null, null
            );

            when(asociacionService.crear(any(), eq(userUuid), any())).thenReturn(resp);
            when(asociacionService.desvincular(eq(1L), any(), eq(userUuid), any())).thenReturn(resp);
            when(solicitudService.solicitarRevocacionAsociacion(eq(1L), any(), eq(userUuid), any())).thenReturn(revocacionResp);

            // Crear
            mockMvcAsociacion.perform(post("/api/v1/asociaciones")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req))
                            .principal(authenticatedToken))
                    .andExpect(status().isCreated());

            // Desvincular
            mockMvcAsociacion.perform(post("/api/v1/asociaciones/1/desvincular")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "Cierre de proceso")))
                            .principal(authenticatedToken))
                    .andExpect(status().isOk());

            // Solicitar revocación cuatro ojos
            mockMvcAsociacion.perform(post("/api/v1/asociaciones/1/solicitudes-revocacion")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "Revocación judicial")))
                            .principal(authenticatedToken))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.estadoSolicitud").value("PENDIENTE"));

            // Endpoint directo retirado -> 410 Gone sin mutar servicio
            mockMvcAsociacion.perform(post("/api/v1/asociaciones/1/revocar")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "Bypass directo")))
                            .principal(authenticatedToken))
                    .andExpect(status().isGone());

            verify(asociacionService).crear(any(), eq(userUuid), any());
            verify(asociacionService).desvincular(eq(1L), eq("Cierre de proceso"), eq(userUuid), any());
            verify(solicitudService).solicitarRevocacionAsociacion(eq(1L), any(), eq(userUuid), any());
        }
    }

    @Nested
    @DisplayName("5. SolicitudCambioController — Principio Cuatro Ojos y Atribución")
    class SolicitudCambioControllerIdentityTests {

        @Test
        @DisplayName("Registrar, aprobar, observar y rechazar reciben el UUID exacto sin colapsar")
        void operacionesSolicitud_atribuyenUuid() throws Exception {
            RegistrarSolicitudCambioRequest req = new RegistrarSolicitudCambioRequest(
                    100L, null, TipoCambio.MODIFICACION_DEPOSITO, "{\"monto\": 1000}", "{\"monto\": 1500}", "a".repeat(64)
            );
            SolicitudCambioResponse resp = new SolicitudCambioResponse(
                    1L, 100L, null, userUuid, null, TipoCambio.MODIFICACION_DEPOSITO,
                    "{\"monto\": 1500}", EstadoSolicitud.PENDIENTE, Instant.now(), null, null
            );

            when(solicitudService.registrar(any(), eq(userUuid), any(), anySet())).thenReturn(resp);
            when(solicitudService.aprobar(eq(1L), eq(userUuid), any(), anySet())).thenReturn(resp);
            when(solicitudService.observar(eq(1L), any(), eq(userUuid), any(), anySet())).thenReturn(resp);
            when(solicitudService.rechazar(eq(1L), any(), eq(userUuid), any(), anySet())).thenReturn(resp);

            // Registrar
            mockMvcSolicitud.perform(post("/api/v1/solicitudes-cambio")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req))
                            .principal(authenticatedToken))
                    .andExpect(status().isCreated());

            // Aprobar
            mockMvcSolicitud.perform(post("/api/v1/solicitudes-cambio/1/aprobar")
                            .principal(authenticatedToken))
                    .andExpect(status().isOk());

            // Observar
            mockMvcSolicitud.perform(post("/api/v1/solicitudes-cambio/1/observar")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "Falta comprobante")))
                            .principal(authenticatedToken))
                    .andExpect(status().isOk());

            // Rechazar
            mockMvcSolicitud.perform(post("/api/v1/solicitudes-cambio/1/rechazar")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("motivo", "Monto no procede")))
                            .principal(authenticatedToken))
                    .andExpect(status().isOk());

            verify(solicitudService).registrar(any(), eq(userUuid), any(), anySet());
            verify(solicitudService).aprobar(eq(1L), eq(userUuid), any(), anySet());
            verify(solicitudService).observar(eq(1L), eq("Falta comprobante"), eq(userUuid), any(), anySet());
            verify(solicitudService).rechazar(eq(1L), eq("Monto no procede"), eq(userUuid), any(), anySet());
        }
    }

    @Nested
    @DisplayName("6. Rechazo Controlado — Respuestas 401 en lugar de 500 ante identidad inválida")
    class ErrorHandlingTests {

        @Test
        @DisplayName("Principal con nombre alfanumérico no-UUID arroja 401 Unauthorized y no 500")
        void principalInvalido_responde401() throws Exception {
            Authentication invalidAuth = new UsernamePasswordAuthenticationToken(
                    "carlos.mendoza", // String crudo sin JudicialUserPrincipal
                    null,
                    List.of(new SimpleGrantedAuthority("ROLE_PERSONAL_JUDICIAL"))
            );

            RegistrarDepositoRequest req = new RegistrarDepositoRequest(
                    10L, null, "DEP-2026-0002", "Banco de la Nación", "PEN", new BigDecimal("100.00"),
                    Instant.now(), "1° Juzgado", "Sec. Flores",
                    "Demandante", "Demandado", "Motivo"
            );

            mockMvcDeposito.perform(post("/api/v1/depositos")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req))
                            .principal(invalidAuth))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));

            verifyNoInteractions(depositoService);
        }
    }
}
