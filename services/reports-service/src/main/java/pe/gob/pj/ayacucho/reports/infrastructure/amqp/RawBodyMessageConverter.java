package pe.gob.pj.ayacucho.reports.infrastructure.amqp;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.MessageConversionException;
import org.springframework.amqp.support.converter.MessageConverter;

/**
 * Conversor del contenedor de escucha de eventos judiciales: entrega el cuerpo AMQP tal cual ({@code byte[]}).
 *
 * <p>{@code ExpedienteEventoConsumer} persiste los bytes originales (TX-1) y los valida y deserializa él mismo
 * (TX-2). judicial-service publica con {@code Jackson2JsonMessageConverter}, que añade la cabecera
 * {@code __TypeId__=pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventEnvelope}; si el contenedor usara ese mismo
 * conversor, Spring AMQP intentaría cargar esa clase (inexistente en reports-service) antes de invocar al consumidor,
 * y el mensaje acabaría en la DLQ por {@code ClassNotFoundException} sin llegar a persistirse.</p>
 *
 * <p>Este conversor no interpreta {@code __TypeId__} ni el {@code content_type} y nunca deserializa objetos Java.</p>
 */
public class RawBodyMessageConverter implements MessageConverter {

    @Override
    public Message toMessage(Object object, MessageProperties messageProperties) {
        if (object instanceof byte[] body) {
            return new Message(body, messageProperties);
        }
        throw new MessageConversionException(
                "RawBodyMessageConverter solo admite byte[]; recibido: " + (object == null ? "null" : object.getClass().getName()));
    }

    @Override
    public Object fromMessage(Message message) {
        return message.getBody();
    }
}
