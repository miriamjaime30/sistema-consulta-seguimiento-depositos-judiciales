package pe.gob.pj.ayacucho.judicial.shared.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Schedules periodic recovery of expired outbox leases. */
@Component
@ConditionalOnProperty(
        prefix = "app.outbox.sweeper",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class OutboxSweeperScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxSweeperScheduler.class);

    private final OutboxSweeperService outboxSweeperService;

    public OutboxSweeperScheduler(OutboxSweeperService outboxSweeperService) {
        this.outboxSweeperService = outboxSweeperService;
    }

    @Scheduled(fixedDelayString = "${app.outbox.sweeper.fixed-delay-ms:30000}")
    public void scheduledSweep() {
        try {
            outboxSweeperService.barrerLeasesExpirados();
        } catch (Exception e) {
            log.error("Error durante el ciclo periódico del sweeper de outbox", e);
        }
    }
}
