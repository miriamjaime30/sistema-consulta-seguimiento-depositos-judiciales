package pe.gob.pj.ayacucho.reports.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import pe.gob.pj.ayacucho.reports.persistence.inbox.InboxClaimRecord;
import pe.gob.pj.ayacucho.reports.persistence.inbox.InboxDurableRepository;
import pe.gob.pj.ayacucho.reports.persistence.inbox.OrphanReceptionRecord;

import java.util.List;
import java.util.UUID;

/**
 * Servicio de barrido y recuperación durable del Inbox.
 * <p>
 * Responsable de:
 * <ol>
 *   <li>Recuperar recepciones huérfanas (sin fila en deduplicación) dejadas por caídas abruptas
 *       del proceso consumidor AMQP tras haber confirmado TX-1.</li>
 *   <li>Reclamar y procesar lotes de reintentos programados (con Full Jitter) que ya alcanzaron
 *       su hora de ejecución (proximo_intento_en <= now).</li>
 * </ol>
 */
@Service
public class InboxSweeperService {

    private static final Logger log = LoggerFactory.getLogger(InboxSweeperService.class);

    private final InboxDurableRepository inboxDurableRepository;
    private final InboxEventProcessor inboxEventProcessor;

    @Value("${app.inbox.sweeper.enabled:false}")
    private boolean enabled;

    @Value("${app.inbox.sweeper.batch-size:50}")
    private int batchSize;

    @Value("${app.inbox.sweeper.orphan-age-seconds:30}")
    private int orphanAgeSeconds;

    @Value("${app.inbox.sweeper.lease-duration-seconds:60}")
    private int leaseDurationSeconds;

    public InboxSweeperService(
            InboxDurableRepository inboxDurableRepository,
            InboxEventProcessor inboxEventProcessor
    ) {
        this.inboxDurableRepository = inboxDurableRepository;
        this.inboxEventProcessor = inboxEventProcessor;
    }

    @Scheduled(fixedDelayString = "${app.inbox.sweeper.delay-ms:5000}")
    public void runScheduledSweeper() {
        if (!enabled) {
            return;
        }

        try {
            int huérfanos = recuperarRecepcionesHuerfanas();
            int reintentos = procesarReintentosProgramados();
            if (huérfanos > 0 || reintentos > 0) {
                log.info("Ciclo Sweeper completado: {} huérfanos recuperados, {} reintentos procesados", huérfanos, reintentos);
            }
        } catch (Exception e) {
            log.error("Error inesperado durante la ejecución del Sweeper: {}", e.getMessage(), e);
        }
    }

    /**
     * Recupera y procesa recepciones huérfanas que quedaron sin fila de deduplicación.
     */
    public int recuperarRecepcionesHuerfanas() {
        List<OrphanReceptionRecord> huerfanos = inboxDurableRepository.reclamarRecepcionesHuerfanas(
                batchSize,
                orphanAgeSeconds
        );

        if (huerfanos.isEmpty()) {
            return 0;
        }

        log.info("Se reclamaron {} recepciones huérfanas para recuperación", huerfanos.size());
        int procesados = 0;
        for (OrphanReceptionRecord orphan : huerfanos) {
            try {
                ProcessingOutcome outcome = inboxEventProcessor.procesarRecepcionHuerfana(orphan);
                log.debug("Huérfano {} procesado con resultado {}", orphan.idRecepcion(), outcome);
                procesados++;
            } catch (Exception e) {
                log.error("Fallo al procesar huérfano ID {}: {}", orphan.idRecepcion(), e.getMessage(), e);
            }
        }
        return procesados;
    }

    /**
     * Reclama y procesa reintentos pendientes cuya ventana de Full Jitter ya venció.
     */
    public int procesarReintentosProgramados() {
        String workerId = "sweeper-" + UUID.randomUUID().toString().substring(0, 8);
        List<InboxClaimRecord> pendientes = inboxDurableRepository.reclamarInboxPendientes(
                batchSize,
                leaseDurationSeconds,
                workerId
        );

        if (pendientes.isEmpty()) {
            return 0;
        }

        log.info("Se reclamaron {} reintentos programados con workerId {}", pendientes.size(), workerId);
        int procesados = 0;
        for (InboxClaimRecord claim : pendientes) {
            try {
                ProcessingOutcome outcome = inboxEventProcessor.procesarReintentoReclamado(claim);
                log.debug("Reintento {} procesado con resultado {}", claim.eventId(), outcome);
                procesados++;
            } catch (Exception e) {
                log.error("Fallo al procesar reintento para eventId {}: {}", claim.eventId(), e.getMessage(), e);
            }
        }
        return procesados;
    }
}
