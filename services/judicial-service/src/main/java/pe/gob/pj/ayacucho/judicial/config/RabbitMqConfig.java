package pe.gob.pj.ayacucho.judicial.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventRouting;

import java.util.HashMap;
import java.util.Map;

/**
 * Configuración de Spring AMQP y topología de RabbitMQ para Judicial Service.
 * Implementa segregación de colas por dominio (depósitos vs solicitudes),
 * Dead Letter Exchanges dedicados y libres de ciclos, Publisher Confirms correlacionados
 * y Publisher Returns con mandatory=true.
 */
@Configuration
public class RabbitMqConfig {

    // ── 1. Exchanges ─────────────────────────────────────────────────────────

    @Bean
    public TopicExchange exchangeJudicialEvents() {
        return ExchangeBuilder.topicExchange(JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS)
                .durable(true)
                .build();
    }

    @Bean
    public DirectExchange dlxDepositos() {
        return ExchangeBuilder.directExchange(JudicialEventRouting.DLX_DEPOSITOS)
                .durable(true)
                .build();
    }

    @Bean
    public DirectExchange dlxSolicitudes() {
        return ExchangeBuilder.directExchange(JudicialEventRouting.DLX_SOLICITUDES)
                .durable(true)
                .build();
    }

    @Bean
    public DirectExchange dlxExpedientes() {
        return ExchangeBuilder.directExchange(JudicialEventRouting.DLX_EXPEDIENTES)
                .durable(true)
                .build();
    }

    // ── 2. Colas y DLQs de Depósitos ─────────────────────────────────────────

    @Bean
    public Queue queueDepositos() {
        Map<String, Object> args = new HashMap<>();
        args.put("x-dead-letter-exchange", JudicialEventRouting.DLX_DEPOSITOS);
        args.put("x-dead-letter-routing-key", JudicialEventRouting.ROUTING_KEY_DEPOSITOS_DLQ);
        return QueueBuilder.durable(JudicialEventRouting.QUEUE_DEPOSITOS)
                .withArguments(args)
                .build();
    }

    @Bean
    public Queue dlqDepositos() {
        // La DLQ NO posee x-dead-letter-exchange saliente para evitar ciclos infinitos de reencolamiento
        return QueueBuilder.durable(JudicialEventRouting.DLQ_DEPOSITOS)
                .build();
    }

    @Bean
    public Binding bindingDepositos(Queue queueDepositos, TopicExchange exchangeJudicialEvents) {
        return BindingBuilder.bind(queueDepositos)
                .to(exchangeJudicialEvents)
                .with(JudicialEventRouting.ROUTING_KEY_DEPOSITOS_PATTERN);
    }

    @Bean
    public Binding bindingDlqDepositos(Queue dlqDepositos, DirectExchange dlxDepositos) {
        return BindingBuilder.bind(dlqDepositos)
                .to(dlxDepositos)
                .with(JudicialEventRouting.ROUTING_KEY_DEPOSITOS_DLQ);
    }

    // ── 3. Colas y DLQs de Solicitudes ───────────────────────────────────────

    @Bean
    public Queue queueSolicitudes() {
        Map<String, Object> args = new HashMap<>();
        args.put("x-dead-letter-exchange", JudicialEventRouting.DLX_SOLICITUDES);
        args.put("x-dead-letter-routing-key", JudicialEventRouting.ROUTING_KEY_SOLICITUDES_DLQ);
        return QueueBuilder.durable(JudicialEventRouting.QUEUE_SOLICITUDES)
                .withArguments(args)
                .build();
    }

    @Bean
    public Queue dlqSolicitudes() {
        // La DLQ NO posee x-dead-letter-exchange saliente para evitar ciclos
        return QueueBuilder.durable(JudicialEventRouting.DLQ_SOLICITUDES)
                .build();
    }

    @Bean
    public Binding bindingSolicitudes(Queue queueSolicitudes, TopicExchange exchangeJudicialEvents) {
        return BindingBuilder.bind(queueSolicitudes)
                .to(exchangeJudicialEvents)
                .with(JudicialEventRouting.ROUTING_KEY_SOLICITUDES_PATTERN);
    }

    @Bean
    public Binding bindingDlqSolicitudes(Queue dlqSolicitudes, DirectExchange dlxSolicitudes) {
        return BindingBuilder.bind(dlqSolicitudes)
                .to(dlxSolicitudes)
                .with(JudicialEventRouting.ROUTING_KEY_SOLICITUDES_DLQ);
    }

    // ── 4. Colas y DLQs de Expedientes ────────────────────────────────────────

    @Bean
    public Queue queueExpedientes() {
        Map<String, Object> args = new HashMap<>();
        args.put("x-dead-letter-exchange", JudicialEventRouting.DLX_EXPEDIENTES);
        args.put("x-dead-letter-routing-key", JudicialEventRouting.ROUTING_KEY_EXPEDIENTES_DLQ);
        return QueueBuilder.durable(JudicialEventRouting.QUEUE_EXPEDIENTES)
                .withArguments(args)
                .build();
    }

    @Bean
    public Queue dlqExpedientes() {
        // La DLQ NO posee x-dead-letter-exchange saliente para evitar ciclos
        return QueueBuilder.durable(JudicialEventRouting.DLQ_EXPEDIENTES)
                .build();
    }

    @Bean
    public Binding bindingExpedientes(Queue queueExpedientes, TopicExchange exchangeJudicialEvents) {
        return BindingBuilder.bind(queueExpedientes)
                .to(exchangeJudicialEvents)
                .with(JudicialEventRouting.ROUTING_KEY_EXPEDIENTES_PATTERN);
    }

    @Bean
    public Binding bindingDlqExpedientes(Queue dlqExpedientes, DirectExchange dlxExpedientes) {
        return BindingBuilder.bind(dlqExpedientes)
                .to(dlxExpedientes)
                .with(JudicialEventRouting.ROUTING_KEY_EXPEDIENTES_DLQ);
    }

    // ── 5. Serialización y Conversión JSON ────────────────────────────────────

    @Bean
    public MessageConverter jsonMessageConverter(ObjectMapper objectMapper) {
        return new Jackson2JsonMessageConverter(objectMapper);
    }

    // ── 6. RabbitTemplate con Confirms, Returns y Mensajes Persistentes ──────

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory, MessageConverter jsonMessageConverter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(jsonMessageConverter);
        template.setMandatory(true); // Requiere Publisher Returns si el mensaje no puede enrutarse
        template.setBeforePublishPostProcessors(message -> {
            message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            return message;
        });
        return template;
    }

    // ── 7. Listener Container Factory con ACK Manual ─────────────────────────

    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory,
            MessageConverter jsonMessageConverter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(jsonMessageConverter);
        factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        factory.setDefaultRequeueRejected(false); // NACK sin requeue envía a DLX
        return factory;
    }
}
