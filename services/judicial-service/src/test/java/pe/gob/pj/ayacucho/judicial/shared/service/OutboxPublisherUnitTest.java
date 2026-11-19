package pe.gob.pj.ayacucho.judicial.shared.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import pe.gob.pj.ayacucho.judicial.shared.domain.EstadoPublicacion;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventEnvelope;
import pe.gob.pj.ayacucho.judicial.shared.metrics.OutboxMetrics;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OutboxPublisherUnitTest {

    private OutboxEventRepository outboxEventRepository;
    private RabbitTemplate rabbitTemplate;
    private ObjectMapper objectMapper;
    private FullJitterBackoff jitterBackoff;
    private OutboxMetrics metrics;
    private OutboxPublisherService publisherService;

    @BeforeEach
    void setUp() {
        outboxEventRepository = mock(OutboxEventRepository.class);
        rabbitTemplate = mock(RabbitTemplate.class);
        objectMapper = new ObjectMapper();
        jitterBackoff = mock(FullJitterBackoff.class);
        metrics = mock(OutboxMetrics.class);

        publisherService = new OutboxPublisherService(
                outboxEventRepository,
                rabbitTemplate,
                objectMapper,
                jitterBackoff,
                metrics
        );
    }

    @Test
    @DisplayName("Publicación exitosa: broker envía ACK y no hay Return -> asienta PUBLICADO")
    void publicacionExitosaConConfirm() {
        UUID idEvento = UUID.randomUUID();
        UUID tokenLease = UUID.randomUUID();
        OutboxEvent evento = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("DEPOSITO_REGISTRADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("10")
                .payload("{\"monto\":1000}")
                .estadoPublicacion(EstadoPublicacion.EN_PROCESO)
                .tokenLease(tokenLease)
                .reservadoPor("worker-test")
                .bloqueadoHasta(Instant.now().plusSeconds(60))
                .creadoEn(Instant.now())
                .reintentos(0)
                .maxReintentos(5)
                .build();

        when(outboxEventRepository.reclamarEventosParaPublicacion(anyInt(), any(), any(), any()))
                .thenReturn(List.of(evento));
        when(outboxEventRepository.asentarPublicacionExitosa(eq(idEvento), eq(tokenLease), any()))
                .thenReturn(1);

        // Simular que RabbitTemplate completa el CorrelationData con ACK
        doAnswer(invocation -> {
            CorrelationData cd = invocation.getArgument(3);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(anyString(), anyString(), any(Object.class), any(CorrelationData.class));

        int procesados = publisherService.publicarEventosPendientes();

        assertEquals(1, procesados);
        verify(outboxEventRepository).asentarPublicacionExitosa(eq(idEvento), eq(tokenLease), any());
        verify(metrics).incrementPublished();
        verify(metrics, never()).incrementLeaseConflicts();
    }

    @Test
    @DisplayName("Conflicto de fencing: asentarPublicacionExitosa afecta 0 filas (worker zombie o lease revocado)")
    void conflictoFencingToken() {
        UUID idEvento = UUID.randomUUID();
        UUID tokenLease = UUID.randomUUID();
        OutboxEvent evento = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("DEPOSITO_REGISTRADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("10")
                .payload("{\"monto\":1000}")
                .estadoPublicacion(EstadoPublicacion.EN_PROCESO)
                .tokenLease(tokenLease)
                .creadoEn(Instant.now())
                .reintentos(0)
                .maxReintentos(5)
                .build();

        when(outboxEventRepository.reclamarEventosParaPublicacion(anyInt(), any(), any(), any()))
                .thenReturn(List.of(evento));
        // Afecta 0 filas: el token fue revocado por el Sweeper
        when(outboxEventRepository.asentarPublicacionExitosa(eq(idEvento), eq(tokenLease), any()))
                .thenReturn(0);

        doAnswer(invocation -> {
            CorrelationData cd = invocation.getArgument(3);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(anyString(), anyString(), any(Object.class), any(CorrelationData.class));

        int procesados = publisherService.publicarEventosPendientes();

        assertEquals(0, procesados);
        verify(metrics).incrementLeaseConflicts();
        verify(metrics, never()).incrementPublished();
    }

    @Test
    @DisplayName("Mensaje no enrutable: Publisher Return recibido -> no asienta éxito y programa reintento")
    void mensajeNoEnrutableRetornado() {
        UUID idEvento = UUID.randomUUID();
        UUID tokenLease = UUID.randomUUID();
        OutboxEvent evento = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("DEPOSITO_REGISTRADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("10")
                .payload("{\"monto\":1000}")
                .estadoPublicacion(EstadoPublicacion.EN_PROCESO)
                .tokenLease(tokenLease)
                .creadoEn(Instant.now())
                .reintentos(1)
                .maxReintentos(5)
                .build();

        when(outboxEventRepository.reclamarEventosParaPublicacion(anyInt(), any(), any(), any()))
                .thenReturn(List.of(evento));
        when(jitterBackoff.calcularProximoIntento(eq(2), any())).thenReturn(Instant.now().plusSeconds(10));
        when(outboxEventRepository.registrarReintentoFallido(eq(idEvento), eq(tokenLease), any(), anyString()))
                .thenReturn(1);

        doAnswer(invocation -> {
            CorrelationData cd = invocation.getArgument(3);
            // Simular Return (NO_ROUTE)
            ReturnedMessage returnedMessage = new ReturnedMessage(
                    new org.springframework.amqp.core.Message(new byte[0]),
                    312,
                    "NO_ROUTE",
                    "scs.judicial.events",
                    "invalid.key"
            );
            cd.setReturned(returnedMessage);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(anyString(), anyString(), any(Object.class), any(CorrelationData.class));

        int procesados = publisherService.publicarEventosPendientes();

        assertEquals(0, procesados);
        verify(outboxEventRepository).registrarReintentoFallido(eq(idEvento), eq(tokenLease), any(), contains("NO_ROUTE"));
        verify(metrics).incrementRetrying();
        verify(metrics, never()).incrementPublished();
    }

    @Test
    @DisplayName("Techo de 5 reintentos alcanzado: pasa a FALLIDO")
    void techoReintentosAlcanzado() {
        UUID idEvento = UUID.randomUUID();
        UUID tokenLease = UUID.randomUUID();
        OutboxEvent evento = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("DEPOSITO_REGISTRADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("10")
                .payload("{\"monto\":1000}")
                .estadoPublicacion(EstadoPublicacion.EN_PROCESO)
                .tokenLease(tokenLease)
                .creadoEn(Instant.now())
                .reintentos(4) // 4 fallos previos, este es el intento 5
                .maxReintentos(5)
                .build();

        when(outboxEventRepository.reclamarEventosParaPublicacion(anyInt(), any(), any(), any()))
                .thenReturn(List.of(evento));
        when(outboxEventRepository.registrarFalloTerminal(eq(idEvento), eq(tokenLease), anyString()))
                .thenReturn(1);

        doAnswer(invocation -> {
            CorrelationData cd = invocation.getArgument(3);
            cd.getFuture().complete(new CorrelationData.Confirm(false, "Broker NACK"));
            return null;
        }).when(rabbitTemplate).convertAndSend(anyString(), anyString(), any(Object.class), any(CorrelationData.class));

        int procesados = publisherService.publicarEventosPendientes();

        assertEquals(0, procesados);
        verify(outboxEventRepository).registrarFalloTerminal(eq(idEvento), eq(tokenLease), contains("NACK"));
        verify(metrics).incrementFailed();
    }
}
