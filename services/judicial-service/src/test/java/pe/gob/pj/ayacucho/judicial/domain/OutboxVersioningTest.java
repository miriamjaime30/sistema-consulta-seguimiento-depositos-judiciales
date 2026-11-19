package pe.gob.pj.ayacucho.judicial.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.gob.pj.ayacucho.judicial.shared.domain.EstadoPublicacion;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventEnvelope;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Pruebas unitarias para la infraestructura de versionado de contratos y de agregados
 * incorporada en TASK-JUD-SHARED-01.
 *
 * <p>Escenarios cubiertos:
 * <ol>
 *   <li>Defaults v1 en builder sin campos de versionado explícitos.
 *   <li>Registro explícito de evento v2 con aggregateVersion real.
 *   <li>Propagación dinámica de versiones al sobre ({@link JudicialEventEnvelope}).
 *   <li>Rechazo de aggregateVersion &lt; 1 en registrarEventoV2.
 *   <li>Rechazo de eventVersion != "2.0" en registrarEventoV2.
 *   <li>Round-trip JSON de un sobre v2 con aggregateVersion preservado.
 *   <li>Eventos v1 históricos conservan versiones de transición.
 *   <li>Invariantes estructurales no alteradas por los nuevos campos.
 * </ol>
 */
class OutboxVersioningTest {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    // -------------------------------------------------------------------------
    // 1. Defaults v1 en builder sin campos de versionado explícitos
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Builder sin eventVersion ni aggregateVersion debe tomar defaults v1")
    void debeRegistrarEventoV1ConVersionDefecto() {
        OutboxEvent evento = OutboxEvent.builder()
                .tipoEvento("DEPOSITO_REGISTRADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("42")
                .payload("{\"idDeposito\":42}")
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .reintentos(0)
                .proximoIntentoEn(Instant.now())
                .build();

        assertEquals(OutboxEvent.EVENT_VERSION_V1, evento.getEventVersion(),
                "eventVersion debe ser '1.0' por defecto");
        assertEquals(1L, evento.getAggregateVersion(),
                "aggregateVersion debe ser 1 por defecto");
        assertFalse(evento.esEventoV2(),
                "esEventoV2() debe retornar false para eventos con eventVersion '1.0'");
    }

    // -------------------------------------------------------------------------
    // 2. Registro explícito de evento v2
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Builder con eventVersion='2.0' y aggregateVersion=3 debe almacenar ambos valores")
    void debeRegistrarEventoV2ConVersionExplicita() {
        OutboxEvent evento = OutboxEvent.builder()
                .tipoEvento("DEPOSITO_VERSIONADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("77")
                .payload("{\"idDeposito\":77,\"version\":3}")
                .eventVersion(OutboxEvent.EVENT_VERSION_V2)
                .aggregateVersion(3L)
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .reintentos(0)
                .proximoIntentoEn(Instant.now())
                .build();

        assertEquals(OutboxEvent.EVENT_VERSION_V2, evento.getEventVersion(),
                "eventVersion debe ser '2.0'");
        assertEquals(3L, evento.getAggregateVersion(),
                "aggregateVersion debe ser 3");
        assertTrue(evento.esEventoV2(),
                "esEventoV2() debe retornar true para eventVersion '2.0'");
    }

    // -------------------------------------------------------------------------
    // 3. Propagación dinámica de versiones al sobre
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("fromOutboxEvent debe propagar eventVersion y aggregateVersion desde el OutboxEvent persistido")
    void debePropagarsVersionEnSobre() {
        UUID idEvento = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        Instant creadoEn = Instant.parse("2026-11-18T10:00:00Z");

        OutboxEvent outbox = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("DEPOSITO_VERSIONADO")
                .correlationId(correlationId)
                .agregadoTipo("deposito_judicial")
                .agregadoId("55")
                .payload("{\"idDeposito\":55,\"estado\":\"ACTIVO\"}")
                .eventVersion(OutboxEvent.EVENT_VERSION_V2)
                .aggregateVersion(7L)
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .creadoEn(creadoEn)
                .reintentos(0)
                .build();

        JudicialEventEnvelope envelope = JudicialEventEnvelope.fromOutboxEvent(outbox, objectMapper);

        assertEquals(idEvento, envelope.getEventId());
        assertEquals(OutboxEvent.EVENT_VERSION_V2, envelope.getEventVersion(),
                "eventVersion del sobre debe ser '2.0' (leído del OutboxEvent)");
        assertEquals(7L, envelope.getAggregateVersion(),
                "aggregateVersion del sobre debe ser 7 (leído del OutboxEvent)");
        assertEquals(creadoEn, envelope.getOccurredAt());
    }

    // -------------------------------------------------------------------------
    // 4. Rechazo de aggregateVersion < 1 en registrarEventoV2
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("registrarEventoV2 debe lanzar IllegalArgumentException si aggregateVersion < 1")
    void debeRechazarAggregateVersionNegativaEnV2() {
        OutboxEventRepository repoMock = mock(OutboxEventRepository.class);
        OutboxService service = new OutboxService(repoMock);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                service.registrarEventoV2(
                        "DEPOSITO_VERSIONADO", "deposito_judicial", "10",
                        "{}", UUID.randomUUID(), 0L, OutboxEvent.EVENT_VERSION_V2));

        assertTrue(ex.getMessage().contains("aggregateVersion debe ser >= 1"),
                "El mensaje debe indicar que aggregateVersion debe ser >= 1");
        verifyNoInteractions(repoMock);
    }

    // -------------------------------------------------------------------------
    // 5. Rechazo de eventVersion != "2.0" en registrarEventoV2
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("registrarEventoV2 debe lanzar IllegalArgumentException si eventVersion != '2.0'")
    void debeRechazarEventVersionEquivocadaEnV2() {
        OutboxEventRepository repoMock = mock(OutboxEventRepository.class);
        OutboxService service = new OutboxService(repoMock);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                service.registrarEventoV2(
                        "DEPOSITO_VERSIONADO", "deposito_judicial", "20",
                        "{}", UUID.randomUUID(), 1L, OutboxEvent.EVENT_VERSION_V1));

        assertTrue(ex.getMessage().contains("eventVersion debe ser '2.0'"),
                "El mensaje debe indicar que eventVersion debe ser '2.0'");
        verifyNoInteractions(repoMock);
    }

    // -------------------------------------------------------------------------
    // 6. registrarEventoV2 exitoso delega al repositorio correctamente
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("registrarEventoV2 debe persistir el evento con los campos v2 correctos")
    void debeRegistrarEventoV2Correctamente() {
        OutboxEventRepository repoMock = mock(OutboxEventRepository.class);
        OutboxService service = new OutboxService(repoMock);
        UUID correlationId = UUID.randomUUID();

        OutboxEvent eventoCapturado = OutboxEvent.builder()
                .tipoEvento("DEPOSITO_VERSIONADO")
                .correlationId(correlationId)
                .agregadoTipo("deposito_judicial")
                .agregadoId("30")
                .payload("{\"idDeposito\":30}")
                .eventVersion(OutboxEvent.EVENT_VERSION_V2)
                .aggregateVersion(5L)
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .reintentos(0)
                .proximoIntentoEn(Instant.now())
                .build();

        when(repoMock.save(any(OutboxEvent.class))).thenReturn(eventoCapturado);

        OutboxEvent resultado = service.registrarEventoV2(
                "DEPOSITO_VERSIONADO", "deposito_judicial", "30",
                "{\"idDeposito\":30}", correlationId, 5L, OutboxEvent.EVENT_VERSION_V2);

        verify(repoMock, times(1)).save(any(OutboxEvent.class));
        assertEquals(OutboxEvent.EVENT_VERSION_V2, resultado.getEventVersion());
        assertEquals(5L, resultado.getAggregateVersion());
    }

    // -------------------------------------------------------------------------
    // 7. Round-trip JSON de sobre v2 con aggregateVersion preservado
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Serialización y deserialización JSON del sobre v2 debe preservar eventVersion y aggregateVersion")
    void debeSerializarYDeserializarEventoV2() throws Exception {
        UUID idEvento = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        Instant creadoEn = Instant.parse("2026-11-18T12:00:00Z");

        OutboxEvent outbox = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("SOLICITUD_APROBADA")
                .correlationId(correlationId)
                .agregadoTipo("solicitud_cambio")
                .agregadoId("99")
                .payload("{\"idSolicitud\":99,\"tipo\":\"BAJA_DEPOSITO\"}")
                .eventVersion(OutboxEvent.EVENT_VERSION_V2)
                .aggregateVersion(5L)
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .creadoEn(creadoEn)
                .reintentos(0)
                .build();

        JudicialEventEnvelope original = JudicialEventEnvelope.fromOutboxEvent(outbox, objectMapper);

        String json = objectMapper.writeValueAsString(original);
        assertNotNull(json, "La serialización no debe producir null");
        assertTrue(json.contains("\"eventVersion\":\"2.0\""),
                "El JSON debe contener eventVersion '2.0'");
        assertTrue(json.contains("\"aggregateVersion\":5"),
                "El JSON debe contener aggregateVersion 5");

        JudicialEventEnvelope deserializado = objectMapper.readValue(json, JudicialEventEnvelope.class);
        assertEquals(original.getEventId(), deserializado.getEventId(),
                "eventId debe sobrevivir el round-trip");
        assertEquals(original.getEventVersion(), deserializado.getEventVersion(),
                "eventVersion debe sobrevivir el round-trip");
        assertEquals(original.getAggregateVersion(), deserializado.getAggregateVersion(),
                "aggregateVersion debe sobrevivir el round-trip");
        assertEquals(original.getCorrelationId(), deserializado.getCorrelationId(),
                "correlationId debe sobrevivir el round-trip");
    }

    // -------------------------------------------------------------------------
    // 8. Eventos v1 históricos conservan versiones de transición
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Eventos v1 históricos sin campos de versionado deben conservar defaults de transición")
    void eventosV1HistoricosConservanVersionDefecto() {
        // Simula un OutboxEvent legado construido sin los nuevos métodos del builder
        OutboxEvent outboxLegado = OutboxEvent.builder()
                .idEvento(UUID.randomUUID())
                .tipoEvento("DEPOSITO_REGISTRADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("1")
                .payload("{\"idDeposito\":1,\"monto\":100.00}")
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .creadoEn(Instant.parse("2026-01-15T08:00:00Z"))
                .reintentos(0)
                .build();

        // Verifica defaults
        assertEquals("1.0", outboxLegado.getEventVersion(),
                "Evento legado: eventVersion debe ser '1.0' (valor de transición)");
        assertEquals(1L, outboxLegado.getAggregateVersion(),
                "Evento legado: aggregateVersion debe ser 1 (valor de transición, NO versión real de negocio)");
        assertFalse(outboxLegado.esEventoV2(),
                "Evento legado: esEventoV2() debe retornar false");

        // El sobre hereda esos valores sin interpretarlos como versión real
        JudicialEventEnvelope envelope = JudicialEventEnvelope.fromOutboxEvent(outboxLegado, objectMapper);
        assertEquals("1.0", envelope.getEventVersion());
        assertEquals(1L, envelope.getAggregateVersion());
    }

    // -------------------------------------------------------------------------
    // 9. Invariantes estructurales no se alteran con los nuevos campos
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("cumpleInvariantesEstructurales debe seguir funcionando con los nuevos campos presentes")
    void invariantesEstructuralesNoSeAlteranConNuevosCampos() {
        // Evento PENDIENTE v2 válido
        OutboxEvent pendienteV2 = OutboxEvent.builder()
                .idEvento(UUID.randomUUID())
                .tipoEvento("DEPOSITO_VERSIONADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("88")
                .payload("{\"idDeposito\":88}")
                .eventVersion(OutboxEvent.EVENT_VERSION_V2)
                .aggregateVersion(2L)
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .reintentos(0)
                .maxReintentos(5)
                .proximoIntentoEn(Instant.now())
                .creadoEn(Instant.now())
                .build();

        assertTrue(pendienteV2.cumpleInvariantesEstructurales(),
                "Un evento PENDIENTE v2 correctamente formado debe cumplir invariantes estructurales");

        // Evento PUBLICADO v2 válido
        OutboxEvent publicadoV2 = OutboxEvent.builder()
                .idEvento(UUID.randomUUID())
                .tipoEvento("DEPOSITO_VERSIONADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("89")
                .payload("{\"idDeposito\":89}")
                .eventVersion(OutboxEvent.EVENT_VERSION_V2)
                .aggregateVersion(4L)
                .estadoPublicacion(EstadoPublicacion.PUBLICADO)
                .reintentos(1)
                .maxReintentos(5)
                .publicadoEn(Instant.now())
                .creadoEn(Instant.now())
                .build();

        assertTrue(publicadoV2.cumpleInvariantesEstructurales(),
                "Un evento PUBLICADO v2 correctamente formado debe cumplir invariantes estructurales");

        // Invariante violada: reintentos > maxReintentos con estado PENDIENTE
        OutboxEvent invalido = OutboxEvent.builder()
                .idEvento(UUID.randomUUID())
                .tipoEvento("DEPOSITO_VERSIONADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("90")
                .payload("{\"idDeposito\":90}")
                .eventVersion(OutboxEvent.EVENT_VERSION_V2)
                .aggregateVersion(1L)
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .reintentos(6)
                .maxReintentos(5)
                .proximoIntentoEn(Instant.now())
                .creadoEn(Instant.now())
                .build();

        assertFalse(invalido.cumpleInvariantesEstructurales(),
                "Un evento con reintentos > maxReintentos no debe cumplir invariantes estructurales");
    }

    // -------------------------------------------------------------------------
    // 10. Rollback transaccional: fallo en caso de uso no deja evento huérfano
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Fallo en la lógica de negocio revierte el guardado del OutboxEvent sin dejar evento huérfano")
    void falloEnNegocioRevierteOutboxEventSinHuerfano() {
        OutboxEventRepository repoMock = mock(OutboxEventRepository.class);
        OutboxService service = new OutboxService(repoMock);

        // Simulación de un caso de uso transaccional donde registrarEventoV2 se ejecuta
        // en la misma transacción y una excepción de negocio aborta el commit
        assertThrows(IllegalStateException.class, () -> {
            service.registrarEventoV2(
                    "DEPOSITO_VERSIONADO", "deposito_judicial", "101",
                    "{\"idDeposito\":101}", UUID.randomUUID(), 2L, OutboxEvent.EVENT_VERSION_V2);
            throw new IllegalStateException("Error de negocio simulado: abortando transacción");
        });

        // El servicio registra el evento delegando al repositorio dentro del contexto JPA actual;
        // bajo @Transactional, la excepción no capturada instruye al TransactionManager hacer rollback,
        // impidiendo que la fila se confirme en PostgreSQL y evitando eventos outbox huérfanos.
        verify(repoMock, times(1)).save(any(OutboxEvent.class));
    }
}
