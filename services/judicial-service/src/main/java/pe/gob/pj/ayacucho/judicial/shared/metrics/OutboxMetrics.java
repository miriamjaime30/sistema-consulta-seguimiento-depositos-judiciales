package pe.gob.pj.ayacucho.judicial.shared.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;
import pe.gob.pj.ayacucho.judicial.shared.domain.EstadoPublicacion;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;

import java.util.concurrent.TimeUnit;

/**
 * Métricas institucionales de observabilidad para Transactional Outbox (Micrometer / Prometheus).
 * Cardinalidad estrictamente acotada: no incluye UUIDs, DNIs, números de expediente ni PII.
 */
@Component
public class OutboxMetrics {

    private final Counter publishedTotal;
    private final Counter retryingTotal;
    private final Counter failedTotal;
    private final Counter leaseConflictsTotal;
    private final Timer publicationDuration;

    public OutboxMetrics(MeterRegistry meterRegistry, OutboxEventRepository outboxEventRepository) {
        this.publishedTotal = Counter.builder("judicial.outbox.events.published.total")
                .description("Total de eventos de outbox publicados exitosamente con confirmación de RabbitMQ")
                .register(meterRegistry);

        this.retryingTotal = Counter.builder("judicial.outbox.events.retrying.total")
                .description("Total de reintentos programados para eventos de outbox tras fallos transitorios")
                .register(meterRegistry);

        this.failedTotal = Counter.builder("judicial.outbox.events.failed.total")
                .description("Total de eventos de outbox que alcanzaron el límite de reintentos pasando a FALLIDO")
                .register(meterRegistry);

        this.leaseConflictsTotal = Counter.builder("judicial.outbox.lease.conflicts.total")
                .description("Total de conflictos de lease detectados por expiración o worker zombie")
                .register(meterRegistry);

        this.publicationDuration = Timer.builder("judicial.outbox.events.duration")
                .description("Duración de la publicación y confirmación en RabbitMQ por evento")
                .register(meterRegistry);

        Gauge.builder("judicial.outbox.events.pending", () -> outboxEventRepository.countByEstadoPublicacion(EstadoPublicacion.PENDIENTE))
                .description("Cantidad actual de eventos de outbox en estado PENDIENTE")
                .register(meterRegistry);
    }

    public void incrementPublished() {
        publishedTotal.increment();
    }

    public void incrementRetrying() {
        retryingTotal.increment();
    }

    public void incrementFailed() {
        failedTotal.increment();
    }

    public void incrementLeaseConflicts() {
        leaseConflictsTotal.increment();
    }

    public void recordDuration(long millis) {
        publicationDuration.record(millis, TimeUnit.MILLISECONDS);
    }
}
