package pe.gob.pj.ayacucho.reports.infrastructure.amqp;

import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Configuración de infraestructura RabbitMQ para reports-service.
 * <p>
 * Declara la topología durable del broker (intercambiadores, colas, DLQ)
 * y configura el contenedor de escucha con confirmación manual (MANUAL ACK)
 * y prefetch unitario (prefetch = 1).
 */
@Configuration
public class RabbitMqConfiguration {

    @Value("${app.rabbitmq.exchange:scs.judicial.events}")
    private String exchangeName;

    @Value("${app.rabbitmq.queue:scs.judicial.expediente-eventos.queue}")
    private String queueName;

    @Value("${app.rabbitmq.routing-key:judicial.expediente.*}")
    private String routingKey;

    @Value("${app.rabbitmq.dlx:scs.judicial.expediente.dlx}")
    private String dlxName;

    @Value("${app.rabbitmq.dlq:scs.judicial.expediente-eventos.dlq}")
    private String dlqName;

    @Value("${app.rabbitmq.dlq-routing-key:judicial.expediente.dlq}")
    private String dlqRoutingKey;

    @Bean
    public TopicExchange judicialEventsExchange() {
        return ExchangeBuilder.topicExchange(exchangeName).durable(true).build();
    }

    @Bean
    public Queue expedienteEventQueue() {
        return QueueBuilder.durable(queueName)
                .deadLetterExchange(dlxName)
                .deadLetterRoutingKey(dlqRoutingKey)
                .build();
    }

    @Bean
    public Binding expedienteEventBinding() {
        return BindingBuilder.bind(expedienteEventQueue())
                .to(judicialEventsExchange())
                .with(routingKey);
    }

    @Bean
    public TopicExchange judicialDlqExchange() {
        return ExchangeBuilder.topicExchange(dlxName).durable(true).build();
    }

    @Bean
    public Queue expedienteDlq() {
        return QueueBuilder.durable(dlqName).build();
    }

    @Bean
    public Binding expedienteDlqBinding() {
        return BindingBuilder.bind(expedienteDlq())
                .to(judicialDlqExchange())
                .with(dlqRoutingKey);
    }

    @Bean
    public MessageConverter jsonMessageConverter(ObjectMapper objectMapper) {
        return new Jackson2JsonMessageConverter(objectMapper);
    }

    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory,
            MessageConverter messageConverter
    ) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(messageConverter);
        factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        factory.setPrefetchCount(1);
        factory.setConcurrentConsumers(1);
        factory.setDefaultRequeueRejected(false);
        return factory;
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory, MessageConverter messageConverter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(messageConverter);
        template.setMandatory(true);
        return template;
    }
}
