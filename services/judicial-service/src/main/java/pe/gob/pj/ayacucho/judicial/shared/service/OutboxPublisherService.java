package pe.gob.pj.ayacucho.judicial.shared.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventEnvelope;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventRouting;
import pe.gob.pj.ayacucho.judicial.shared.metrics.OutboxMetrics;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;

import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Publicador transaccional confiable de eventos hacia RabbitMQ (Transactional Outbox Pattern).
 * Garantías:
 * - Publicación at-least-once.
 * - Reserva concurrente atómica con FOR UPDATE SKIP LOCKED.
 * - Fencing token impredecible por reserva contra workers zombies.
 * - Confirmación estricta: Publisher Confirms correlacionados + Publisher Returns.
 * - Reintentos con Full Jitter canónico (techo de 5 reintentos).
 * - Transacciones de base de datos cortas y desacopladas de las operaciones de red.
 */
@Service
public class OutboxPublisherService {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisherService.class);

    private final OutboxEventRepository outboxEventRepository;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final FullJitterBackoff jitterBackoff;
    private final OutboxMetrics metrics;
    private final TransactionTemplate transactionTemplate;

    @Value("${app.outbox.publisher.batch-size:10}")
    private int batchSize;

    @Value("${app.outbox.publisher.lease-duration-seconds:60}")
    private int leaseDurationSeconds;

    @Value("${app.outbox.publisher.enabled:true}")
    private boolean enabled = true;

    private final String workerId;

    public OutboxPublisherService(OutboxEventRepository outboxEventRepository,
                                  RabbitTemplate rabbitTemplate,
                                  ObjectMapper objectMapper,
                                  FullJitterBackoff jitterBackoff,
                                  OutboxMetrics metrics) {
        this(outboxEventRepository, rabbitTemplate, objectMapper, jitterBackoff, metrics, null);
    }

    @Autowired
    public OutboxPublisherService(OutboxEventRepository outboxEventRepository,
                                  RabbitTemplate rabbitTemplate,
                                  ObjectMapper objectMapper,
                                  FullJitterBackoff jitterBackoff,
                                  OutboxMetrics metrics,
                                  @Autowired(required = false) PlatformTransactionManager transactionManager) {
        this.outboxEventRepository = outboxEventRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.jitterBackoff = jitterBackoff;
        this.metrics = metrics;

        if (transactionManager != null) {
            this.transactionTemplate = new TransactionTemplate(transactionManager);
            this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        } else {
            this.transactionTemplate = null;
        }

        String host = "unknown";
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception ignored) {
        }
        this.workerId = "worker-" + host + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * Tarea periódica de sondeo y publicación.
     * Solo ejecuta el sondeo si app.outbox.publisher.enabled es true (por defecto true).
     */
    @Scheduled(fixedDelayString = "${app.outbox.publisher.fixed-delay-ms:5000}")
    public void scheduledPublish() {
        if (!enabled) {
            log.trace("Publicación outbox omitida: app.outbox.publisher.enabled=false");
            return;
        }
        try {
            publicarEventosPendientes();
        } catch (Exception e) {
            log.error("Error imprevisto en ciclo scheduled de publicación outbox", e);
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * Ejecuta una ronda de sondeo, reserva y publicación de eventos pendientes.
     * Retorna la cantidad de eventos procesados en esta iteración.
     */
    public int publicarEventosPendientes() {
        // 1. Reserva atómica en transacción DB corta (FOR UPDATE SKIP LOCKED)
        List<OutboxEvent> reclamados = reclamarLoteTransaccional();
        if (reclamados.isEmpty()) {
            return 0;
        }

        log.debug("Worker '{}' reservó {} evento(s) para publicación", workerId, reclamados.size());

        int publicados = 0;
        // 2. Publicación de red FUERA de la transacción de reserva
        for (OutboxEvent evento : reclamados) {
            boolean exito = publicarEventoIndividual(evento);
            if (exito) {
                publicados++;
            }
        }
        return publicados;
    }

    private <T> T executeInTransaction(TransactionCallback<T> action) {
        if (transactionTemplate != null) {
            return transactionTemplate.execute(action);
        }
        return action.doInTransaction(null);
    }

    public List<OutboxEvent> reclamarLoteTransaccional() {
        return executeInTransaction(status -> {
            Instant ahora = Instant.now();
            Instant bloqueadoHasta = ahora.plus(Duration.ofSeconds(leaseDurationSeconds));
            return outboxEventRepository.reclamarEventosParaPublicacion(batchSize, ahora, bloqueadoHasta, workerId);
        });
    }

    /**
     * Publica un evento en RabbitMQ y asienta el resultado en la base de datos de manera atómica.
     */
    private boolean publicarEventoIndividual(OutboxEvent evento) {
        long start = System.currentTimeMillis();
        UUID idEvento = evento.getIdEvento();
        UUID tokenLease = evento.getTokenLease();

        try {
            String routingKey = JudicialEventRouting.resolveRoutingKey(evento.getTipoEvento());
            JudicialEventEnvelope envelope = JudicialEventEnvelope.fromOutboxEvent(evento, objectMapper);

            CorrelationData correlationData = new CorrelationData(idEvento.toString());

            // Publicación hacia el exchange topic principal
            rabbitTemplate.convertAndSend(
                    JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS,
                    routingKey,
                    envelope,
                    correlationData
            );

            // Espera de confirmación del broker (Publisher Confirm)
            CorrelationData.Confirm confirm = correlationData.getFuture().get(5, TimeUnit.SECONDS);
            ReturnedMessage returned = correlationData.getReturned();

            if (confirm != null && confirm.isAck() && returned == null) {
                // Éxito confirmado por el broker
                boolean asentado = asentarExitoTransaccional(idEvento, tokenLease);
                if (asentado) {
                    metrics.incrementPublished();
                    metrics.recordDuration(System.currentTimeMillis() - start);
                    log.info("Evento outbox publicado exitosamente: id={}, tipo={}, routingKey={}",
                            idEvento, evento.getTipoEvento(), routingKey);
                    return true;
                } else {
                    metrics.incrementLeaseConflicts();
                    log.warn("Conflicto de lease al asentar evento publicado: id={}. El lease expiró o fue revocado.", idEvento);
                    return false;
                }
            } else {
                // NACK o retorno por mensaje no enrutable
                String motivoError = (returned != null)
                        ? "Mensaje retornado por no enrutable (replyCode=" + returned.getReplyCode() + ", text=" + returned.getReplyText() + ")"
                        : "Publisher NACK recibido del broker RabbitMQ";
                asentarFalloTransaccional(evento, motivoError);
                return false;
            }

        } catch (Exception e) {
            String errorMsg = "Fallo durante publicación RabbitMQ: " + e.getMessage();
            log.warn("Error al publicar evento outbox id={}: {}", idEvento, errorMsg);
            asentarFalloTransaccional(evento, errorMsg);
            return false;
        }
    }

    public boolean asentarExitoTransaccional(UUID idEvento, UUID tokenLease) {
        Boolean result = executeInTransaction(status -> {
            int filas = outboxEventRepository.asentarPublicacionExitosa(idEvento, tokenLease, Instant.now());
            return filas == 1;
        });
        return Boolean.TRUE.equals(result);
    }

    public void asentarFalloTransaccional(OutboxEvent evento, String motivoError) {
        executeInTransaction(status -> {
            UUID idEvento = evento.getIdEvento();
            UUID tokenLease = evento.getTokenLease();
            int siguienteIntento = evento.getReintentos() + 1;

            if (siguienteIntento >= evento.getMaxReintentos()) {
                int filas = outboxEventRepository.registrarFalloTerminal(idEvento, tokenLease, motivoError);
                if (filas == 1) {
                    metrics.incrementFailed();
                    log.error("Evento outbox id={} pasó a estado terminal FALLIDO tras {} reintentos. Causa: {}",
                            idEvento, siguienteIntento, motivoError);
                } else {
                    metrics.incrementLeaseConflicts();
                    log.warn("Conflicto de lease al registrar fallo terminal de evento id={}", idEvento);
                }
            } else {
                Instant proximoIntento = jitterBackoff.calcularProximoIntento(siguienteIntento, Instant.now());
                int filas = outboxEventRepository.registrarReintentoFallido(idEvento, tokenLease, proximoIntento, motivoError);
                if (filas == 1) {
                    metrics.incrementRetrying();
                    log.warn("Evento outbox id={} programado para reintento {} en {} con Full Jitter. Causa: {}",
                            idEvento, siguienteIntento, proximoIntento, motivoError);
                } else {
                    metrics.incrementLeaseConflicts();
                    log.warn("Conflicto de lease al registrar reintento fallido de evento id={}", idEvento);
                }
            }
            return null;
        });
    }

    public String getWorkerId() {
        return workerId;
    }
}
