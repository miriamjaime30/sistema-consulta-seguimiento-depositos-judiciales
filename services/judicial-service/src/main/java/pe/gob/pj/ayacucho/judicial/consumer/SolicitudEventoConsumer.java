package pe.gob.pj.ayacucho.judicial.consumer;

import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventEnvelope;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventRouting;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Consumidor de referencia para eventos de solicitudes de cambio.
 * Demuestra la segregación de colas por agregado y deduplicación con clave compuesta.
 */
@Component
public class SolicitudEventoConsumer {

    private static final Logger log = LoggerFactory.getLogger(SolicitudEventoConsumer.class);
    public static final String CONSUMER_ID = "judicial-solicitud-consumer";
    public static final int MAX_REINTENTOS_LOCALES = 3;

    private final IdempotentConsumerService idempotentConsumerService;
    private final AtomicInteger efectosProcesadosCount = new AtomicInteger(0);
    private final AtomicInteger duplicadosOmitidosCount = new AtomicInteger(0);

    public SolicitudEventoConsumer(IdempotentConsumerService idempotentConsumerService) {
        this.idempotentConsumerService = idempotentConsumerService;
    }

    @RabbitListener(queues = JudicialEventRouting.QUEUE_SOLICITUDES, ackMode = "MANUAL")
    public void onMessage(@Payload JudicialEventEnvelope envelope,
                          Channel channel,
                          @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) throws IOException {
        log.debug("Recibido evento en {} (deliveryTag={}): id={}, version={}",
                JudicialEventRouting.QUEUE_SOLICITUDES, deliveryTag, envelope.getEventId(), envelope.getEventVersion());

        if (!JudicialEventEnvelope.CURRENT_VERSION.equals(envelope.getEventVersion())) {
            log.error("Fallo permanente: versión de contrato incompatible '{}' en solicitud id={}. Enviando a DLQ.",
                    envelope.getEventVersion(), envelope.getEventId());
            channel.basicNack(deliveryTag, false, false);
            return;
        }

        int intento = 0;
        while (intento < MAX_REINTENTOS_LOCALES) {
            intento++;
            try {
                boolean procesado = idempotentConsumerService.procesarEventoTransaccional(
                        envelope,
                        CONSUMER_ID,
                        () -> {
                            efectosProcesadosCount.incrementAndGet();
                            log.debug("Efecto de negocio ejecutado para solicitud: {}", envelope.getAggregateId());
                        }
                );

                if (!procesado) {
                    duplicadosOmitidosCount.incrementAndGet();
                }

                channel.basicAck(deliveryTag, false);
                return;

            } catch (Exception e) {
                log.warn("Fallo transitorio en intento {}/{} procesando solicitud id={}: {}",
                        intento, MAX_REINTENTOS_LOCALES, envelope.getEventId(), e.getMessage());

                if (intento >= MAX_REINTENTOS_LOCALES) {
                    channel.basicNack(deliveryTag, false, false);
                    return;
                }

                try {
                    Thread.sleep(100L * intento);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    channel.basicNack(deliveryTag, false, false);
                    return;
                }
            }
        }
    }

    public int getEfectosProcesadosCount() {
        return efectosProcesadosCount.get();
    }

    public int getDuplicadosOmitidosCount() {
        return duplicadosOmitidosCount.get();
    }

    public void resetCounts() {
        efectosProcesadosCount.set(0);
        duplicadosOmitidosCount.set(0);
    }
}
