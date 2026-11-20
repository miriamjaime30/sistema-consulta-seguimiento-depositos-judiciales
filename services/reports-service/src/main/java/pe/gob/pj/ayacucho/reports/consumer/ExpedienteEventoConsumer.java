package pe.gob.pj.ayacucho.reports.consumer;

import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import pe.gob.pj.ayacucho.reports.infrastructure.amqp.ListenerProtectionService;
import pe.gob.pj.ayacucho.reports.service.InboxEventProcessor;
import pe.gob.pj.ayacucho.reports.service.ProcessingOutcome;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * Consumidor AMQP para eventos judiciales del agregado Expediente (ECST V2).
 * <p>
 * Implementa el protocolo riguroso de confirmación manual (AcknowledgeMode.MANUAL)
 * garantizando la invariante de no pérdida de mensajes y ausencia de ciclos
 * infinitos de redelivery inmediato (anti-nack storms):
 * <ol>
 *   <li>TX-1 (REQUIRES_NEW): Persistencia inmutable de la trama binaria. Si falla por indisponibilidad
 *       de PostgreSQL, se activa ListenerProtectionService con backoff progresivo y se suspende
 *       la recepción para prevenir tormentas de NACK.</li>
 *   <li>TX-2: Validación, canonización RFC 8785, control de versiones monotónicas y confirmación.</li>
 *   <li>TX-3: Si TX-2 experimenta fallo transitorio, se programa el reintento con Full Jitter
 *       y se emite basicAck(deliveryTag, false), trasladando la responsabilidad de recuperación
 *       a la base de datos PostgreSQL mediante InboxSweeperService.</li>
 * </ol>
 */
@Component
public class ExpedienteEventoConsumer {

    private static final Logger log = LoggerFactory.getLogger(ExpedienteEventoConsumer.class);

    private final InboxEventProcessor inboxEventProcessor;
    private final ListenerProtectionService listenerProtectionService;

    public ExpedienteEventoConsumer(
            InboxEventProcessor inboxEventProcessor,
            ListenerProtectionService listenerProtectionService
    ) {
        this.inboxEventProcessor = inboxEventProcessor;
        this.listenerProtectionService = listenerProtectionService;
    }

    @RabbitListener(
            id = "${app.rabbitmq.listener.id:expedienteEventoListenerContainer}",
            queues = "${app.rabbitmq.queue:scs.judicial.expediente-eventos.queue}",
            containerFactory = "rabbitListenerContainerFactory",
            autoStartup = "${app.rabbitmq.listener.enabled:false}"
    )
    public void onMessage(
            Message message,
            Channel channel,
            @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag
    ) throws IOException {
        // Guarda preventiva: si el listener está en período de protección, reencolar inmediatamente sin tocar BD
        if (listenerProtectionService.isSuspended()) {
            log.warn("Mensaje deliveryTag {} recibido mientras el listener está suspendido por protección de base de datos. Reencolando inmediatamente.", deliveryTag);
            try {
                channel.basicNack(deliveryTag, false, true);
            } catch (Exception nackEx) {
                log.debug("No se pudo emitir basicNack con listener suspendido: {}", nackEx.getMessage());
            }
            return;
        }

        byte[] rawBytes = message.getBody();
        MessageProperties props = message.getMessageProperties();
        String routingKey = props != null ? props.getReceivedRoutingKey() : null;
        String messageId = props != null ? props.getMessageId() : null;
        OffsetDateTime receivedAt = OffsetDateTime.now(ZoneOffset.UTC);

        log.debug("Mensaje recibido en consumidor AMQP. RoutingKey: {}, Tag: {}", routingKey, deliveryTag);

        long idRecepcion;

        // ═══════════════════════════════════════════════════════════════
        // FASE 1: TX-1 — Persistencia incondicional de bytes originales
        // ═══════════════════════════════════════════════════════════════
        try {
            idRecepcion = inboxEventProcessor.persistirRecepcionTx1(rawBytes, routingKey, messageId, receivedAt);
            listenerProtectionService.notificarExito();
        } catch (Exception e) {
            log.error("Fallo crítico en TX-1 (persistencia de trama). Reencolando mensaje en RabbitMQ: {}", e.getMessage(), e);

            if (listenerProtectionService.isTransientDatabaseException(e)) {
                log.warn("Detectada indisponibilidad transitoria de PostgreSQL en TX-1. Activando protección y suspensión temporal del listener.");
                listenerProtectionService.notificarFalloBaseDatos(e);
            }

            // Si la base de datos no pudo persistir los bytes, el mensaje debe reencolarse
            try {
                channel.basicNack(deliveryTag, false, true);
            } catch (Exception nackEx) {
                log.debug("No se pudo emitir basicNack tras fallo en TX-1: {}", nackEx.getMessage());
            }
            return;
        }

        // ═══════════════════════════════════════════════════════════════
        // FASE 2: TX-2 — Procesamiento transaccional de negocio
        // ═══════════════════════════════════════════════════════════════
        try {
            ProcessingOutcome outcome = inboxEventProcessor.procesarEventoTx2(idRecepcion, rawBytes, routingKey);
            log.debug("Resultado de procesamiento TX-2 para idRecepcion {}: {}", idRecepcion, outcome);

            // Una vez procesado, duplicado exacto, colisión o anomalía registrada, se confirma con ACK
            channel.basicAck(deliveryTag, false);

        } catch (Exception e) {
            log.warn("Excepción durante TX-2 en idRecepcion {}. Iniciando recuperación TX-3: {}", idRecepcion, e.getMessage());

            // ═══════════════════════════════════════════════════════════════
            // FASE 3: TX-3 — Fallo transitorio durable con Full Jitter
            // ═══════════════════════════════════════════════════════════════
            try {
                // Registrar fallo transitorio en PostgreSQL para que el Sweeper lo reintente
                inboxEventProcessor.registrarFalloTransitorioTx3(
                        null, null, 0L, 0, e.getMessage(), idRecepcion, rawBytes
                );
                // Confirmamos con ACK porque PostgreSQL asumió durablemente la custodia y el reintento
                channel.basicAck(deliveryTag, false);

            } catch (Exception ex3) {
                log.error("Fallo crítico en TX-3. Reencolando mensaje en RabbitMQ: {}", ex3.getMessage(), ex3);
                if (listenerProtectionService.isTransientDatabaseException(ex3)) {
                    listenerProtectionService.notificarFalloBaseDatos(ex3);
                }
                try {
                    channel.basicNack(deliveryTag, false, true);
                } catch (Exception nackEx) {
                    log.debug("No se pudo emitir basicNack tras fallo en TX-3: {}", nackEx.getMessage());
                }
            }
        }
    }
}
