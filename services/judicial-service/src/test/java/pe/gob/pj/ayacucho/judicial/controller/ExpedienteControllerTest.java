package pe.gob.pj.ayacucho.judicial.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import pe.gob.pj.ayacucho.judicial.expediente.controller.ExpedienteController;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ActualizarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.expediente.dto.RegistrarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.service.ExpedienteService;
import pe.gob.pj.ayacucho.judicial.shared.exception.GlobalExceptionHandler;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("ExpedienteController — Pruebas Unitarias de Endpoints")
class ExpedienteControllerTest {

    private MockMvc mockMvc;

    @Mock
    private ExpedienteService expedienteService;

    @Mock
    private Authentication authentication;

    @InjectMocks
    private ExpedienteController expedienteController;

    private ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(expedienteController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("POST /api/v1/expedientes retorna 201 Created con ExpedienteResponse y atribuye UUID real")
    void registrar_retorna201Created() throws Exception {
        UUID expectedUserUuid = UUID.randomUUID();
        RegistrarExpedienteRequest req = new RegistrarExpedienteRequest(
            "00347-2024-0-AYAC-JR-FA-01", 2024, "AYAC", "JR", "FA", "01", "ALIMENTOS", "Dr. GARCIA", "Sra. LOPEZ"
        );
        ExpedienteResponse resp = new ExpedienteResponse(
            1L, "00347-2024-0-AYAC-JR-FA-01", 2024, "AYAC", "JR", "FA", "01",
            "EN_TRAMITE", "ALIMENTOS", "Dr. GARCIA", "Sra. LOPEZ", Instant.now(), Instant.now(), 1L
        );

        when(authentication.isAuthenticated()).thenReturn(true);
        when(authentication.getName()).thenReturn(expectedUserUuid.toString());
        when(expedienteService.registrar(any(), eq(expectedUserUuid), any())).thenReturn(resp);

        mockMvc.perform(post("/api/v1/expedientes")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req))
                .principal(authentication))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.idExpediente").value(1L))
            .andExpect(jsonPath("$.numeroExpediente").value("00347-2024-0-AYAC-JR-FA-01"))
            .andExpect(jsonPath("$.versionAgregado").value(1L));

        verify(expedienteService).registrar(any(), eq(expectedUserUuid), any());
    }

    @Test
    @DisplayName("PUT /api/v1/expedientes/{id} retorna 200 OK con versión actualizada y atribuye UUID real")
    void actualizar_retorna200Ok() throws Exception {
        UUID expectedUserUuid = UUID.randomUUID();
        ActualizarExpedienteRequest req = new ActualizarExpedienteRequest("EN_EJECUCION", "CIVIL", null, null);
        ExpedienteResponse resp = new ExpedienteResponse(
            1L, "00347-2024-0-AYAC-JR-FA-01", 2024, "AYAC", "JR", "FA", "01",
            "EN_EJECUCION", "CIVIL", "Dr. GARCIA", "Sra. LOPEZ", Instant.now(), Instant.now(), 2L
        );

        when(authentication.isAuthenticated()).thenReturn(true);
        when(authentication.getName()).thenReturn(expectedUserUuid.toString());
        when(expedienteService.actualizar(eq(1L), any(), eq(expectedUserUuid), any())).thenReturn(resp);

        mockMvc.perform(put("/api/v1/expedientes/1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req))
                .principal(authentication))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.estado").value("EN_EJECUCION"))
            .andExpect(jsonPath("$.versionAgregado").value(2L));

        verify(expedienteService).actualizar(eq(1L), any(), eq(expectedUserUuid), any());
    }

    @Test
    @DisplayName("POST /api/v1/expedientes rechaza con 401 si authentication no está autenticado o es inválido (sin fallback de ceros)")
    void registrar_rechazaCon401SinFallbackDeCeros() throws Exception {
        RegistrarExpedienteRequest req = new RegistrarExpedienteRequest(
            "00347-2024-0-AYAC-JR-FA-01", 2024, "AYAC", "JR", "FA", "01", "ALIMENTOS", "Dr. GARCIA", "Sra. LOPEZ"
        );

        when(authentication.isAuthenticated()).thenReturn(false);

        mockMvc.perform(post("/api/v1/expedientes")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req))
                .principal(authentication))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.status").value(401));

        verifyNoInteractions(expedienteService);
    }

    @Test
    @DisplayName("GET /api/v1/expedientes/{id} retorna 200 OK")
    void buscarPorId_retorna200Ok() throws Exception {
        ExpedienteResponse resp = new ExpedienteResponse(
            1L, "00347-2024-0-AYAC-JR-FA-01", 2024, "AYAC", "JR", "FA", "01",
            "EN_TRAMITE", "ALIMENTOS", "Dr. GARCIA", "Sra. LOPEZ", Instant.now(), Instant.now(), 1L
        );

        when(expedienteService.buscarPorId(1L)).thenReturn(resp);

        mockMvc.perform(get("/api/v1/expedientes/1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.idExpediente").value(1L));
    }

    @Test
    @DisplayName("GET /api/v1/expedientes/numero/{numero} retorna 200 OK")
    void buscarPorNumero_retorna200Ok() throws Exception {
        ExpedienteResponse resp = new ExpedienteResponse(
            1L, "00347-2024-0-AYAC-JR-FA-01", 2024, "AYAC", "JR", "FA", "01",
            "EN_TRAMITE", "ALIMENTOS", "Dr. GARCIA", "Sra. LOPEZ", Instant.now(), Instant.now(), 1L
        );

        when(expedienteService.buscarPorNumero("00347-2024-0-AYAC-JR-FA-01")).thenReturn(resp);

        mockMvc.perform(get("/api/v1/expedientes/numero/00347-2024-0-AYAC-JR-FA-01"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.numeroExpediente").value("00347-2024-0-AYAC-JR-FA-01"));
    }
}
