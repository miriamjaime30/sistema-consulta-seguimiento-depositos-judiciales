package pe.gob.pj.ayacucho.judicial.shared.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.metrics.OutboxMetrics;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;

import java.time.Instant;
import java.util.List;

/**
 * Servicio de barrido y recuperación automática de leases vencidos (Sweeper).
 * Detecta eventos en estado EN_PROCESO cuyo bloqueado_hasta ha expirado (por pausas de GC, caídas de workers, etc.),
 * revoca de forma atómica su lease_token, incrementa el contador de reintentos y:
 * - Si reintentos < max_reintentos: programa un nuevo proximo_intento_en con Full Jitter y pasa a PENDIENTE.
 * - Si reintentos >= max_reintentos: pasa el evento a FALLIDO conservando el registro del error.
 * Los workers zombies quedan automáticamente inhabilitados para confirmar o modificar el registro.
 */
@Service
public class OutboxSweeperService {

    private static final Logger log = LoggerFactory.getLogger(OutboxSweeperService.class);

    @PersistenceContext
    private EntityManager entityManager;

    private final OutboxEventRepository outboxEventRepository;
    private final FullJitterBackoff jitterBackoff;
    private final OutboxMetrics metrics;

    public OutboxSweeperService(OutboxEventRepository outboxEventRepository,
                                FullJitterBackoff jitterBackoff,
                                OutboxMetrics metrics) {
        this.outboxEventRepository = outboxEventRepository;
        this.jitterBackoff = jitterBackoff;
        this.metrics = metrics;
    }

    /**
     * Tarea periódica de barrido de leases vencidos.
     */
    @Scheduled(fixedDelayString = "${app.outbox.sweeper.fixed-delay-ms:30000}")
    public void scheduledSweep() {
        try {
            barrerLeasesExpirados();
        } catch (Exception e) {
            log.error("Error durante el ciclo periódico del sweeper de outbox", e);
        }
    }

    /**
     * Recupera atómicamente todos los eventos con lease vencido.
     * Retorna la cantidad de eventos recuperados.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @SuppressWarnings("unchecked")
    public int barrerLeasesExpirados() {
        Instant ahora = Instant.now();

        // Selección bloqueante con SKIP LOCKED de los eventos con lease expirado
        String selectSql = """
            SELECT *
            FROM outbox_event
            WHERE estado_publicacion = 'EN_PROCESO'
              AND bloqueado_hasta < :ahora
            FOR UPDATE SKIP LOCKED
            """;

        List<OutboxEvent> expirados = entityManager.createNativeQuery(selectSql, OutboxEvent.class)
                .setParameter("ahora", ahora)
                .getResultList();

        if (expirados.isEmpty()) {
            return 0;
        }

        log.warn("Sweeper detectó {} evento(s) con lease expirado", expirados.size());
        int recuperados = 0;

        for (OutboxEvent evento : expirados) {
            int siguienteIntento = evento.getReintentos() + 1;
            String errorMsg = "Lease expirado (bloqueado_hasta=" + evento.getBloqueadoHasta() + ") recuperado por Sweeper";

            if (siguienteIntento >= evento.getMaxReintentos()) {
                int filas = outboxEventRepository.registrarFalloTerminal(
                        evento.getIdEvento(),
                        evento.getTokenLease(),
                        errorMsg
                );
                if (filas == 1) {
                    metrics.incrementFailed();
                    metrics.incrementLeaseConflicts();
                    recuperados++;
                    log.error("Sweeper pasó a FALLIDO el evento id={} tras agotar {} reintentos",
                            evento.getIdEvento(), siguienteIntento);
                }
            } else {
                Instant proximoIntento = jitterBackoff.calcularProximoIntento(siguienteIntento, ahora);
                int filas = outboxEventRepository.registrarReintentoFallido(
                        evento.getIdEvento(),
                        evento.getTokenLease(),
                        proximoIntento,
                        errorMsg
                );
                if (filas == 1) {
                    metrics.incrementRetrying();
                    metrics.incrementLeaseConflicts();
                    recuperados++;
                    log.warn("Sweeper revocó lease y retornó a PENDIENTE el evento id={} (intento {}) para {}",
                            evento.getIdEvento(), siguienteIntento, proximoIntento);
                }
            }
        }

        return recuperados;
    }
}
