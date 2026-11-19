package pe.gob.pj.ayacucho.judicial.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ActualizarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.expediente.dto.RegistrarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.expediente.service.ExpedienteService;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.exception.ExpedienteNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("ExpedienteService — Pruebas Unitarias de Dominio y Outbox V2")
class ExpedienteServiceTest {

    @Mock
    private ExpedienteRepository expedienteRepository;

    @Mock
    private AuditoriaJudicialService auditoria;

    @Mock
    private OutboxService outboxService;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @InjectMocks
    private ExpedienteService expedienteService;

    private RegistrarExpedienteRequest requestValido;
    private Expediente expedientePersistido;
    private UUID idUsuario;

    @BeforeEach
    void setUp() {
        idUsuario = UUID.randomUUID();
        requestValido = new RegistrarExpedienteRequest(
            "00347-2024-0-AYAC-JR-FA-01",
            2024,
            "AYAC",
            "JR",
            "FA",
            "01",
            "ALIMENTOS",
            "Dr. GARCIA",
            "Sra. LOPEZ"
        );
        expedientePersistido = Expediente.builder()
            .idExpediente(1L)
            .numeroExpediente("00347-2024-0-AYAC-JR-FA-01")
            .anio(2024)
            .codigoDistritoJudicial("AYAC")
            .tipoOrgano("JR")
            .especialidad("FA")
            .numeroJuzgado("01")
            .estado("EN_TRAMITE")
            .materia("ALIMENTOS")
            .juez("Dr. GARCIA")
            .secretario("Sra. LOPEZ")
            .versionAgregado(1L)
            .creadoEn(Instant.now())
            .actualizadoEn(Instant.now())
            .build();
    }

    @Test
    @DisplayName("Registrar expediente válido debe persistir y emitir evento Outbox V2 con versionAgregado=1")
    void registrar_datosValidos_persisteYEmiteEventoOutboxV2ConVersion1() throws Exception {
        when(expedienteRepository.findByNumeroExpediente(anyString())).thenReturn(Optional.empty());
        when(expedienteRepository.save(any(Expediente.class))).thenReturn(expedientePersistido);

        ExpedienteResponse response = expedienteService.registrar(requestValido, idUsuario, "127.0.0.1");

        assertThat(response).isNotNull();
        assertThat(response.idExpediente()).isEqualTo(1L);
        assertThat(response.numeroExpediente()).isEqualTo("00347-2024-0-AYAC-JR-FA-01");
        assertThat(response.versionAgregado()).isEqualTo(1L);

        verify(expedienteRepository).save(any(Expediente.class));
        verify(auditoria).registrar(eq(idUsuario), eq("EXPEDIENTE_REGISTRADO"), eq("expediente"), anyString(), anyString(), anyString());

        // Verificar emisión Outbox V2
        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(outboxService).registrarEventoV2(
            eq("EXPEDIENTE_REGISTRADO"),
            eq("expediente"),
            eq("1"),
            payloadCaptor.capture(),
            isNull(),
            eq(1L),
            eq(OutboxEvent.EVENT_VERSION_V2)
        );

        String payloadJson = payloadCaptor.getValue();
        JsonNode json = objectMapper.readTree(payloadJson);
        assertThat(json.get("expedienteId").asLong()).isEqualTo(1L);
        assertThat(json.get("numeroExpediente").asText()).isEqualTo("00347-2024-0-AYAC-JR-FA-01");
        assertThat(json.get("estado").asText()).isEqualTo("EN_TRAMITE");
        assertThat(json.get("materia").asText()).isEqualTo("ALIMENTOS");
        assertThat(json.get("versionAgregado").asLong()).isEqualTo(1L);

        // Minimización de datos (Ley N° 29733): Sin juez, sin secretario, sin DNI
        assertThat(json.has("juez")).isFalse();
        assertThat(json.has("secretario")).isFalse();
        assertThat(json.has("dni")).isFalse();
    }

    @Test
    @DisplayName("Registrar expediente con número duplicado debe lanzar DataIntegrityViolationException sin emitir evento")
    void registrar_numeroDuplicado_lanzaExcepcion() {
        when(expedienteRepository.findByNumeroExpediente(anyString()))
            .thenReturn(Optional.of(expedientePersistido));

        assertThatThrownBy(() -> expedienteService.registrar(requestValido, idUsuario, "127.0.0.1"))
            .isInstanceOf(DataIntegrityViolationException.class);

        verify(expedienteRepository, never()).save(any());
        verifyNoInteractions(outboxService);
    }

    @Test
    @DisplayName("Registrar con número en formato inválido debe lanzar IllegalArgumentException sin emitir evento")
    void registrar_formatoNumeroInvalido_lanzaExcepcion() {
        RegistrarExpedienteRequest reqInvalido = new RegistrarExpedienteRequest(
            "NUMERO-INVALIDO",
            2024, "AYAC", "JR", "FA", "01", null, null, null
        );

        assertThatThrownBy(() -> expedienteService.registrar(reqInvalido, idUsuario, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Formato de expediente inválido");

        verifyNoInteractions(outboxService);
    }

    @Test
    @DisplayName("Registrar con incoherencia año en número vs campo anio debe lanzar excepción sin emitir evento")
    void registrar_incoherenciaAnio_lanzaExcepcion() {
        RegistrarExpedienteRequest reqIncoherente = new RegistrarExpedienteRequest(
            "00347-2024-0-AYAC-JR-FA-01",
            2023, "AYAC", "JR", "FA", "01", null, null, null
        );

        assertThatThrownBy(() -> expedienteService.registrar(reqIncoherente, idUsuario, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Incoherencia en expediente");

        verifyNoInteractions(outboxService);
    }

    @Test
    @DisplayName("Actualizar expediente con cambio de estado sustantivo debe incrementar versionAgregado y emitir Outbox V2")
    void actualizar_modificacionSustantivaEstado_incrementaVersionYEmitEventoV2() throws Exception {
        when(expedienteRepository.findById(1L)).thenReturn(Optional.of(expedientePersistido));
        when(expedienteRepository.save(any(Expediente.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ActualizarExpedienteRequest updateReq = new ActualizarExpedienteRequest("EN_EJECUCION", null, null, null);
        ExpedienteResponse response = expedienteService.actualizar(1L, updateReq, idUsuario, "127.0.0.1");

        assertThat(response).isNotNull();
        assertThat(response.estado()).isEqualTo("EN_EJECUCION");
        assertThat(response.versionAgregado()).isEqualTo(2L);

        verify(expedienteRepository).save(expedientePersistido);
        verify(auditoria).registrar(eq(idUsuario), eq("EXPEDIENTE_ACTUALIZADO"), eq("expediente"), eq("1"), anyString(), anyString());

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(outboxService).registrarEventoV2(
            eq("EXPEDIENTE_ACTUALIZADO"),
            eq("expediente"),
            eq("1"),
            payloadCaptor.capture(),
            isNull(),
            eq(2L),
            eq(OutboxEvent.EVENT_VERSION_V2)
        );

        JsonNode json = objectMapper.readTree(payloadCaptor.getValue());
        assertThat(json.get("estado").asText()).isEqualTo("EN_EJECUCION");
        assertThat(json.get("versionAgregado").asLong()).isEqualTo(2L);
        assertThat(json.has("juez")).isFalse();
        assertThat(json.has("secretario")).isFalse();
    }

    @Test
    @DisplayName("Actualizar expediente con cambio de materia debe incrementar versionAgregado a 2 y emitir Outbox V2")
    void actualizar_modificacionSustantivaMateria_incrementaVersionYEmitEventoV2() throws Exception {
        when(expedienteRepository.findById(1L)).thenReturn(Optional.of(expedientePersistido));
        when(expedienteRepository.save(any(Expediente.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ActualizarExpedienteRequest updateReq = new ActualizarExpedienteRequest(null, "FAMILIA - ALIMENTOS", null, null);
        ExpedienteResponse response = expedienteService.actualizar(1L, updateReq, idUsuario, "127.0.0.1");

        assertThat(response.materia()).isEqualTo("FAMILIA - ALIMENTOS");
        assertThat(response.versionAgregado()).isEqualTo(2L);

        verify(outboxService).registrarEventoV2(
            eq("EXPEDIENTE_ACTUALIZADO"),
            eq("expediente"),
            eq("1"),
            anyString(),
            isNull(),
            eq(2L),
            eq(OutboxEvent.EVENT_VERSION_V2)
        );
    }

    @Test
    @DisplayName("Actualizar sin cambios efectivos (NO-OP) NO debe incrementar versionAgregado ni emitir evento Outbox")
    void actualizar_sinCambiosEfectivos_noIncrementaVersionNiEmiteEvento() {
        when(expedienteRepository.findById(1L)).thenReturn(Optional.of(expedientePersistido));

        // Solicitud con valores idénticos a los existentes
        ActualizarExpedienteRequest reqIdentico = new ActualizarExpedienteRequest("EN_TRAMITE", "ALIMENTOS", "Dr. GARCIA", "Sra. LOPEZ");
        ExpedienteResponse response = expedienteService.actualizar(1L, reqIdentico, idUsuario, "127.0.0.1");

        assertThat(response).isNotNull();
        assertThat(response.versionAgregado()).isEqualTo(1L);

        // No se debe persistir ni generar eventos ni auditar
        verify(expedienteRepository, never()).save(any());
        verifyNoInteractions(outboxService);
        verifyNoInteractions(auditoria);
    }

    @Test
    @DisplayName("Dos modificaciones sustantivas consecutivas deben generar versiones monotónicas 2 y 3")
    void actualizar_dosModificacionesConsecutivas_generanVersionesMonotonicas() {
        when(expedienteRepository.findById(1L)).thenReturn(Optional.of(expedientePersistido));
        when(expedienteRepository.save(any(Expediente.class))).thenAnswer(invocation -> invocation.getArgument(0));

        // Primera modificación (v1 -> v2)
        ActualizarExpedienteRequest mod1 = new ActualizarExpedienteRequest("EN_EJECUCION", null, null, null);
        ExpedienteResponse resp1 = expedienteService.actualizar(1L, mod1, idUsuario, "127.0.0.1");
        assertThat(resp1.versionAgregado()).isEqualTo(2L);

        // Segunda modificación (v2 -> v3)
        ActualizarExpedienteRequest mod2 = new ActualizarExpedienteRequest("RESUELTO", null, null, null);
        ExpedienteResponse resp2 = expedienteService.actualizar(1L, mod2, idUsuario, "127.0.0.1");
        assertThat(resp2.versionAgregado()).isEqualTo(3L);

        // Verificar que se emitieron ambos eventos con sus respectivas versiones monotónicas
        verify(outboxService).registrarEventoV2(
            eq("EXPEDIENTE_ACTUALIZADO"), eq("expediente"), eq("1"), anyString(), isNull(), eq(2L), eq(OutboxEvent.EVENT_VERSION_V2));
        verify(outboxService).registrarEventoV2(
            eq("EXPEDIENTE_ACTUALIZADO"), eq("expediente"), eq("1"), anyString(), isNull(), eq(3L), eq(OutboxEvent.EVENT_VERSION_V2));
    }

    @Test
    @DisplayName("Actualizar expediente inexistente debe lanzar ExpedienteNotFoundException sin emitir evento")
    void actualizar_expedienteInexistente_lanzaExcepcion() {
        when(expedienteRepository.findById(999L)).thenReturn(Optional.empty());

        ActualizarExpedienteRequest req = new ActualizarExpedienteRequest("EN_EJECUCION", null, null, null);
        assertThatThrownBy(() -> expedienteService.actualizar(999L, req, idUsuario, "127.0.0.1"))
            .isInstanceOf(ExpedienteNotFoundException.class);

        verifyNoInteractions(outboxService);
    }

    @Test
    @DisplayName("buscarPorId con id inexistente debe lanzar ExpedienteNotFoundException")
    void buscarPorId_inexistente_lanzaExcepcion() {
        when(expedienteRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> expedienteService.buscarPorId(99L))
            .isInstanceOf(ExpedienteNotFoundException.class);
    }

    @Test
    @DisplayName("buscarPorNumero existente debe retornar respuesta")
    void buscarPorNumero_existente_retornaRespuesta() {
        when(expedienteRepository.findByNumeroExpediente("00347-2024-0-AYAC-JR-FA-01"))
            .thenReturn(Optional.of(expedientePersistido));

        ExpedienteResponse response = expedienteService.buscarPorNumero("00347-2024-0-AYAC-JR-FA-01");
        assertThat(response.idExpediente()).isEqualTo(1L);
        assertThat(response.versionAgregado()).isEqualTo(1L);
    }
}
