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
 * Consumidor de referencia para eventos de depósitos judiciales.
 * Implementa confirmación manual (basicAck) POST-COMMIT, deduplicación idempotente
 * y enrutamiento a DLQ sin ciclos ante fallos permanentes o reintentos agotados.
 */
@Component
public class DepositoEventoConsumer {

    private static final Logger log = LoggerFactory.getLogger(DepositoEventoConsumer.class);
    public static final String CONSUMER_ID = "judicial-deposito-consumer";
    public static final int MAX_REINTENTOS_LOCALES = 3;

    private final IdempotentConsumerService idempotentConsumerService;
    private final AtomicInteger efectosProcesadosCount = new AtomicInteger(0);
    private final AtomicInteger duplicadosOmitidosCount = new AtomicInteger(0);

    public DepositoEventoConsumer(IdempotentConsumerService idempotentConsumerService) {
        this.idempotentConsumerService = idempotentConsumerService;
    }

    @RabbitListener(queues = JudicialEventRouting.QUEUE_DEPOSITOS, ackMode = "MANUAL")
    public void onMessage(@Payload JudicialEventEnvelope envelope,
                          Channel channel,
                          @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) throws IOException {
        log.debug("Recibido evento en {} (deliveryTag={}): id={}, version={}",
                JudicialEventRouting.QUEUE_DEPOSITOS, deliveryTag, envelope.getEventId(), envelope.getEventVersion());

        // 1. Validación de versión y contrato (Fallo permanente)
        if (!JudicialEventEnvelope.CURRENT_VERSION.equals(envelope.getEventVersion())) {
            log.error("Fallo permanente: versión de contrato incompatible '{}' en evento id={}. Enviando a DLQ sin reintento.",
                    envelope.getEventVersion(), envelope.getEventId());
            // basicNack con requeue=false desvía a la DLX sin generar ciclo
            channel.basicNack(deliveryTag, false, false);
            return;
        }

        // 2. Ejecución con reintentos locales para fallos transitorios
        int intento = 0;
        while (intento < MAX_REINTENTOS_LOCALES) {
            intento++;
            try {
                // 3. Deduplicación y efecto transaccional en PostgreSQL
                boolean procesado = idempotentConsumerService.procesarEventoTransaccional(
                        envelope,
                        CONSUMER_ID,
                        () -> {
                            // Efecto de referencia
                            efectosProcesadosCount.incrementAndGet();
                            log.debug("Efecto de negocio ejecutado para depósito: {}", envelope.getAggregateId());
                        }
                );

                if (!procesado) {
                    duplicadosOmitidosCount.incrementAndGet();
                }

                // 4. Confirmación manual ÚNICAMENTE tras el commit exitoso de la transacción
                channel.basicAck(deliveryTag, false);
                return;

            } catch (Exception e) {
                log.warn("Fallo transitorio en intento {}/{} procesando evento id={}: {}",
                        intento, MAX_REINTENTOS_LOCALES, envelope.getEventId(), e.getMessage());

                if (intento >= MAX_REINTENTOS_LOCALES) {
                    log.error("Agotados {} reintentos locales para evento id={}. Desviando a DLQ.",
                            MAX_REINTENTOS_LOCALES, envelope.getEventId());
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
