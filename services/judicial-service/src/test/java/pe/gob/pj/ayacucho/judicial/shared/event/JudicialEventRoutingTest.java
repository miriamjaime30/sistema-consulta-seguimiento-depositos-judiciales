package pe.gob.pj.ayacucho.judicial.shared.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import pe.gob.pj.ayacucho.judicial.shared.metrics.OutboxMetrics;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;
import pe.gob.pj.ayacucho.judicial.shared.service.FullJitterBackoff;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxPublisherService;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/**
 * Pruebas unitarias de resolución de routing keys y control de ejecución del scheduler.
 * TASK-JUD-06-C-01.
 */
class JudicialEventRoutingTest {

    @Test
    @DisplayName("EXPEDIENTE_REGISTRADO debe mapear a judicial.expediente.registrado")
    void resolveRoutingKey_expedienteRegistrado_retornaRoutingKeyCorrecta() {
        String routingKey = JudicialEventRouting.resolveRoutingKey("EXPEDIENTE_REGISTRADO");
        assertEquals("judicial.expediente.registrado", routingKey);
        assertEquals(JudicialEventRouting.ROUTING_KEY_EXPEDIENTE_REGISTRADO, routingKey);
    }

    @Test
    @DisplayName("EXPEDIENTE_ACTUALIZADO debe mapear a judicial.expediente.actualizado")
    void resolveRoutingKey_expedienteActualizado_retornaRoutingKeyCorrecta() {
        String routingKey = JudicialEventRouting.resolveRoutingKey("EXPEDIENTE_ACTUALIZADO");
        assertEquals("judicial.expediente.actualizado", routingKey);
        assertEquals(JudicialEventRouting.ROUTING_KEY_EXPEDIENTE_ACTUALIZADO, routingKey);
    }

    @Test
    @DisplayName("Los eventos preexistentes (depósitos y solicitudes) deben conservar intactas sus routing keys")
    void resolveRoutingKey_eventosPreexistentes_conservanRutasOriginales() {
        assertEquals("judicial.deposito.registrado", JudicialEventRouting.resolveRoutingKey("DEPOSITO_REGISTRADO"));
        assertEquals("judicial.deposito.versionado", JudicialEventRouting.resolveRoutingKey("DEPOSITO_VERSIONADO"));
        assertEquals("judicial.solicitud.aprobada", JudicialEventRouting.resolveRoutingKey("SOLICITUD_APROBADA"));
    }

    @Test
    @DisplayName("Eventos no registrados o desconocidos deben arrojar IllegalArgumentException")
    void resolveRoutingKey_eventoDesconocido_arrojaExcepcion() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> JudicialEventRouting.resolveRoutingKey("EVENTO_NO_RECONOCIDO"));
        assertTrue(ex.getMessage().contains("Tipo de evento no mapeado a topología RabbitMQ: EVENTO_NO_RECONOCIDO"));
    }

    @Test
    @DisplayName("Tipo de evento nulo debe arrojar IllegalArgumentException")
    void resolveRoutingKey_tipoNulo_arrojaExcepcion() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> JudicialEventRouting.resolveRoutingKey(null));
        assertTrue(ex.getMessage().contains("El tipo de evento no puede ser nulo"));
    }

    // ── Pruebas del control de ejecución del scheduler del publicador ──────────

    @Test
    @DisplayName("Scheduler habilitado por defecto: scheduledPublish invoca la búsqueda de eventos")
    void scheduler_habilitadoPorDefecto_ejecutaSondeo() {
        OutboxEventRepository repo = mock(OutboxEventRepository.class);
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        ObjectMapper mapper = new ObjectMapper();
        FullJitterBackoff jitter = mock(FullJitterBackoff.class);
        OutboxMetrics metrics = mock(OutboxMetrics.class);

        when(repo.reclamarEventosParaPublicacion(anyInt(), any(), any(), any()))
                .thenReturn(Collections.emptyList());

        OutboxPublisherService publisher = new OutboxPublisherService(repo, rabbitTemplate, mapper, jitter, metrics);

        // Por defecto enabled = true
        assertTrue(publisher.isEnabled());

        publisher.scheduledPublish();

        // Debe haber intentado reclamar eventos en la BD
        verify(repo, times(1)).reclamarEventosParaPublicacion(anyInt(), any(), any(), any());
    }

    @Test
    @DisplayName("Scheduler deshabilitado (enabled=false): scheduledPublish no ejecuta sondeo en BD")
    void scheduler_deshabilitado_omiteSondeo() {
        OutboxEventRepository repo = mock(OutboxEventRepository.class);
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        ObjectMapper mapper = new ObjectMapper();
        FullJitterBackoff jitter = mock(FullJitterBackoff.class);
        OutboxMetrics metrics = mock(OutboxMetrics.class);

        OutboxPublisherService publisher = new OutboxPublisherService(repo, rabbitTemplate, mapper, jitter, metrics);

        // Deshabilitar scheduler
        publisher.setEnabled(false);
        assertFalse(publisher.isEnabled());

        publisher.scheduledPublish();

        // NO debe interactuar con el repositorio para reclamar eventos
        verify(repo, never()).reclamarEventosParaPublicacion(anyInt(), any(), any(), any());
    }

    @Test
    @DisplayName("Scheduler habilitado explícitamente (enabled=true): scheduledPublish reanuda el sondeo")
    void scheduler_habilitadoExplicito_ejecutaSondeo() {
        OutboxEventRepository repo = mock(OutboxEventRepository.class);
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        ObjectMapper mapper = new ObjectMapper();
        FullJitterBackoff jitter = mock(FullJitterBackoff.class);
        OutboxMetrics metrics = mock(OutboxMetrics.class);

        when(repo.reclamarEventosParaPublicacion(anyInt(), any(), any(), any()))
                .thenReturn(Collections.emptyList());

        OutboxPublisherService publisher = new OutboxPublisherService(repo, rabbitTemplate, mapper, jitter, metrics);

        // Simular apagado y reencendido
        publisher.setEnabled(false);
        publisher.scheduledPublish();
        verify(repo, never()).reclamarEventosParaPublicacion(anyInt(), any(), any(), any());

        publisher.setEnabled(true);
        publisher.scheduledPublish();
        verify(repo, times(1)).reclamarEventosParaPublicacion(anyInt(), any(), any(), any());
    }
}
