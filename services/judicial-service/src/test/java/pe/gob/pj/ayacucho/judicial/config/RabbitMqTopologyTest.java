package pe.gob.pj.ayacucho.judicial.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventRouting;

import static org.junit.jupiter.api.Assertions.*;

class RabbitMqTopologyTest {

    private final RabbitMqConfig config = new RabbitMqConfig();

    @Test
    @DisplayName("Debe verificar que los exchanges sean durables y no auto-delete")
    void validaExchanges() {
        TopicExchange topic = config.exchangeJudicialEvents();
        assertEquals(JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS, topic.getName());
        assertTrue(topic.isDurable());
        assertFalse(topic.isAutoDelete());

        DirectExchange dlxDep = config.dlxDepositos();
        assertEquals(JudicialEventRouting.DLX_DEPOSITOS, dlxDep.getName());
        assertTrue(dlxDep.isDurable());

        DirectExchange dlxSol = config.dlxSolicitudes();
        assertEquals(JudicialEventRouting.DLX_SOLICITUDES, dlxSol.getName());
        assertTrue(dlxSol.isDurable());

        DirectExchange dlxExp = config.dlxExpedientes();
        assertEquals(JudicialEventRouting.DLX_EXPEDIENTES, dlxExp.getName());
        assertTrue(dlxExp.isDurable());
    }

    @Test
    @DisplayName("Debe verificar que las colas principales tengan DLX y las DLQ no generen ciclos")
    void validaColasYDeadLetter() {
        // Colas de depósitos
        Queue queueDep = config.queueDepositos();
        assertEquals(JudicialEventRouting.QUEUE_DEPOSITOS, queueDep.getName());
        assertEquals(JudicialEventRouting.DLX_DEPOSITOS, queueDep.getArguments().get("x-dead-letter-exchange"));
        assertEquals(JudicialEventRouting.ROUTING_KEY_DEPOSITOS_DLQ, queueDep.getArguments().get("x-dead-letter-routing-key"));

        Queue dlqDep = config.dlqDepositos();
        assertEquals(JudicialEventRouting.DLQ_DEPOSITOS, dlqDep.getName());
        assertNull(dlqDep.getArguments().get("x-dead-letter-exchange"), "DLQ no debe tener DLX saliente para evitar ciclos");

        // Colas de solicitudes
        Queue queueSol = config.queueSolicitudes();
        assertEquals(JudicialEventRouting.QUEUE_SOLICITUDES, queueSol.getName());
        assertEquals(JudicialEventRouting.DLX_SOLICITUDES, queueSol.getArguments().get("x-dead-letter-exchange"));
        assertEquals(JudicialEventRouting.ROUTING_KEY_SOLICITUDES_DLQ, queueSol.getArguments().get("x-dead-letter-routing-key"));

        Queue dlqSol = config.dlqSolicitudes();
        assertEquals(JudicialEventRouting.DLQ_SOLICITUDES, dlqSol.getName());
        assertNull(dlqSol.getArguments().get("x-dead-letter-exchange"), "DLQ de solicitudes no debe tener DLX saliente");

        // Colas de expedientes
        Queue queueExp = config.queueExpedientes();
        assertEquals(JudicialEventRouting.QUEUE_EXPEDIENTES, queueExp.getName());
        assertEquals(JudicialEventRouting.DLX_EXPEDIENTES, queueExp.getArguments().get("x-dead-letter-exchange"));
        assertEquals(JudicialEventRouting.ROUTING_KEY_EXPEDIENTES_DLQ, queueExp.getArguments().get("x-dead-letter-routing-key"));

        Queue dlqExp = config.dlqExpedientes();
        assertEquals(JudicialEventRouting.DLQ_EXPEDIENTES, dlqExp.getName());
        assertNull(dlqExp.getArguments().get("x-dead-letter-exchange"), "DLQ de expedientes no debe tener DLX saliente");
    }

    @Test
    @DisplayName("Debe validar los bindings de enrutamiento")
    void validaBindings() {
        Binding bDep = config.bindingDepositos(config.queueDepositos(), config.exchangeJudicialEvents());
        assertEquals(JudicialEventRouting.ROUTING_KEY_DEPOSITOS_PATTERN, bDep.getRoutingKey());

        Binding bDlqDep = config.bindingDlqDepositos(config.dlqDepositos(), config.dlxDepositos());
        assertEquals(JudicialEventRouting.ROUTING_KEY_DEPOSITOS_DLQ, bDlqDep.getRoutingKey());

        Binding bSol = config.bindingSolicitudes(config.queueSolicitudes(), config.exchangeJudicialEvents());
        assertEquals(JudicialEventRouting.ROUTING_KEY_SOLICITUDES_PATTERN, bSol.getRoutingKey());

        Binding bDlqSol = config.bindingDlqSolicitudes(config.dlqSolicitudes(), config.dlxSolicitudes());
        assertEquals(JudicialEventRouting.ROUTING_KEY_SOLICITUDES_DLQ, bDlqSol.getRoutingKey());

        Binding bExp = config.bindingExpedientes(config.queueExpedientes(), config.exchangeJudicialEvents());
        assertEquals(JudicialEventRouting.ROUTING_KEY_EXPEDIENTES_PATTERN, bExp.getRoutingKey());

        Binding bDlqExp = config.bindingDlqExpedientes(config.dlqExpedientes(), config.dlxExpedientes());
        assertEquals(JudicialEventRouting.ROUTING_KEY_EXPEDIENTES_DLQ, bDlqExp.getRoutingKey());
    }

    @Test
    @DisplayName("Debe resolver routing keys para eventos existentes y rechazar eventos no mapeados")
    void validaMapeoRoutingKeys() {
        assertEquals("judicial.deposito.registrado", JudicialEventRouting.resolveRoutingKey("DEPOSITO_REGISTRADO"));
        assertEquals("judicial.deposito.versionado", JudicialEventRouting.resolveRoutingKey("DEPOSITO_VERSIONADO"));
        assertEquals("judicial.solicitud.aprobada", JudicialEventRouting.resolveRoutingKey("SOLICITUD_APROBADA"));
        assertEquals("judicial.expediente.registrado", JudicialEventRouting.resolveRoutingKey("EXPEDIENTE_REGISTRADO"));
        assertEquals("judicial.expediente.actualizado", JudicialEventRouting.resolveRoutingKey("EXPEDIENTE_ACTUALIZADO"));

        assertThrows(IllegalArgumentException.class, () -> JudicialEventRouting.resolveRoutingKey("EVENTO_DESCONOCIDO"));
        assertThrows(IllegalArgumentException.class, () -> JudicialEventRouting.resolveRoutingKey(null));
    }
}
