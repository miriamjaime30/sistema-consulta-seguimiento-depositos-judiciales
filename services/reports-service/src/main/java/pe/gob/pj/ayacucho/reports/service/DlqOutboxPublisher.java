package pe.gob.pj.ayacucho.reports.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import pe.gob.pj.ayacucho.reports.persistence.dlq.DlqClaimRecord;
import pe.gob.pj.ayacucho.reports.persistence.dlq.DlqOutboxRepository;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Publicador durable de la bandeja de salida hacia Dead Letter Queue (DLQ Outbox).
 * <p>
 * Implementa el patrón Outbox transaccional para eventos anómalos o terminales
 * que ya habían recibido ACK en RabbitMQ, asegurando que se publiquen
 * obligatoriamente con confirmación del broker (Publisher Confirms + Mandatory).
 */
@Service
public class DlqOutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(DlqOutboxPublisher.class);

    private final DlqOutboxRepository dlqOutboxRepository;
    private final RabbitTemplate rabbitTemplate;

    @Value("${app.inbox.dlq-publisher.enabled:false}")
    private boolean enabled;

    @Value("${app.inbox.dlq-publisher.batch-size:50}")
    private int batchSize;

    @Value("${app.inbox.dlq-publisher.lease-seconds:60}")
    private int leaseSeconds;

    public DlqOutboxPublisher(
            DlqOutboxRepository dlqOutboxRepository,
            RabbitTemplate rabbitTemplate
    ) {
        this.dlqOutboxRepository = dlqOutboxRepository;
        this.rabbitTemplate = rabbitTemplate;
    }

    @Scheduled(fixedDelayString = "${app.inbox.dlq-publisher.delay-ms:5000}")
    public void runScheduledPublisher() {
        if (!enabled) {
            return;
        }

        try {
            int publicados = publicarDlqPendientes();
            if (publicados > 0) {
                log.info("Ciclo DLQ Publisher completado: {} mensajes publicados", publicados);
            }
        } catch (Exception e) {
            log.error("Error durante la publicación de DLQ Outbox: {}", e.getMessage(), e);
        }
    }

    /**
     * Reclama y publica mensajes pendientes de la bandeja DLQ Outbox en el broker.
     */
    public int publicarDlqPendientes() {
        String workerId = "dlq-pub-" + UUID.randomUUID().toString().substring(0, 8);
        List<DlqClaimRecord> lotes = dlqOutboxRepository.reclamarDlqOutbox(
                batchSize,
                leaseSeconds,
                workerId
        );

        if (lotes.isEmpty()) {
            return 0;
        }

        log.info("Se reclamaron {} mensajes pendientes para publicar en DLQ", lotes.size());
        int exitosos = 0;

        for (DlqClaimRecord claim : lotes) {
            try {
                MessageProperties props = new MessageProperties();
                props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
                props.setHeader("x-dlq-idempotency-key", claim.idempotencyKey());
                props.setHeader("x-original-exchange", claim.exchangeName());
                props.setHeader("x-original-routing-key", claim.routingKey());
                if (claim.eventId() != null) {
                    props.setHeader("x-event-id", claim.eventId().toString());
                }

                Message amqpMessage = new Message(claim.rawMessageBytes(), props);
                CorrelationData correlationData = new CorrelationData(claim.idempotencyKey());

                rabbitTemplate.send(claim.exchangeName(), claim.routingKey(), amqpMessage, correlationData);

                CorrelationData.Confirm confirm = correlationData.getFuture().get(5, TimeUnit.SECONDS);
                ReturnedMessage returned = correlationData.getReturned();

                if (confirm != null && confirm.isAck() && returned == null) {
                    boolean confirmado = dlqOutboxRepository.confirmarPublicacionDlq(claim.idDlq(), claim.tokenLease());
                    if (confirmado) {
                        log.info("Mensaje DLQ {} publicado y confirmado exitosamente", claim.idDlq());
                        exitosos++;
                    } else {
                        log.warn("No se pudo confirmar en BD la publicación DLQ {} (fencing/lease expirado)", claim.idDlq());
                    }
                } else {
                    String motivoFallo = (returned != null) ? ("Mensaje retornado por broker: " + returned.getReplyText())
                            : (confirm != null ? confirm.getReason() : "Broker NACK o timeout sin confirmación");
                    log.error("Fallo al publicar en DLQ para ID {}: {}", claim.idDlq(), motivoFallo);
                    dlqOutboxRepository.fallarPublicacionDlq(claim.idDlq(), claim.tokenLease(), motivoFallo);
                }

            } catch (Exception e) {
                log.error("Excepción al publicar en DLQ para ID {}: {}", claim.idDlq(), e.getMessage(), e);
                dlqOutboxRepository.fallarPublicacionDlq(claim.idDlq(), claim.tokenLease(), e.getMessage());
            }
        }

        return exitosos;
    }
}
