package pe.gob.pj.ayacucho.reports.infrastructure.amqp;

import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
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

    /**
     * DLX de expedientes. judicial-service, productor de los eventos, es el propietario de este exchange y lo
     * declara como {@code direct} ({@code RabbitMqConfig.dlxExpedientes()}). Declararlo aquí con otro tipo hace
     * que RabbitMQ rechace la segunda declaración con {@code 406 PRECONDITION_FAILED}; ver
     * {@code docs/architecture/propuesta-migracion-dlx-expedientes.md}. La DLQ se enlaza con la clave literal
     * {@code judicial.expediente.dlq}, por lo que el enrutamiento no cambia respecto de {@code topic}.
     */
    @Bean
    public DirectExchange judicialDlqExchange() {
        return ExchangeBuilder.directExchange(dlxName).durable(true).build();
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

    /**
     * El contenedor entrega el cuerpo sin convertir ({@link RawBodyMessageConverter}): el consumidor persiste y valida
     * los bytes él mismo, y la cabecera {@code __TypeId__} de judicial-service nombra una clase que aquí no existe.
     */
    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory
    ) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(new RawBodyMessageConverter());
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
