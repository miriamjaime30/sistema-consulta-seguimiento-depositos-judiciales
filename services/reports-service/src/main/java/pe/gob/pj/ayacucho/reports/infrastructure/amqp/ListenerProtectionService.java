package pe.gob.pj.ayacucho.reports.infrastructure.amqp;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.listener.MessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;

import javax.sql.DataSource;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Servicio de protección y recuperación automática del listener AMQP
 * ante indisponibilidad transitoria de PostgreSQL en TX-1.
 * <p>
 * Elimina la tormenta de NACK y redelivery inmediato deteniendo el contenedor
 * de forma asíncrona (evitando deadlocks con el hilo consumidor) y gestionando
 * un backoff progresivo con jitter hasta que la conectividad se restablece.
 */
@Service
public class ListenerProtectionService {

    private static final Logger log = LoggerFactory.getLogger(ListenerProtectionService.class);

    private final RabbitListenerEndpointRegistry registry;
    private final DataSource dataSource;
    private final ListenerProtectionProperties properties;

    @Value("${app.rabbitmq.listener.id:expedienteEventoListenerContainer}")
    private String listenerId;

    private final AtomicBoolean suspended = new AtomicBoolean(false);
    private final AtomicBoolean handlingOutage = new AtomicBoolean(false);
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicLong ultimoBackoffCalculadoMs = new AtomicLong(0L);

    private final ScheduledExecutorService scheduler;
    private final ExecutorService asyncStopExecutor;
    private final ExecutorService pingExecutor;

    public ListenerProtectionService(
            RabbitListenerEndpointRegistry registry,
            DataSource dataSource,
            ListenerProtectionProperties properties
    ) {
        this.registry = registry;
        this.dataSource = dataSource;
        this.properties = properties;

        this.scheduler = Executors.newSingleThreadScheduledExecutor(createThreadFactory("listener-protection-sched"));
        this.asyncStopExecutor = Executors.newSingleThreadExecutor(createThreadFactory("listener-protection-stop"));
        this.pingExecutor = Executors.newSingleThreadExecutor(createThreadFactory("listener-protection-ping"));
    }

    private static ThreadFactory createThreadFactory(String prefix) {
        return r -> {
            Thread t = new Thread(r, prefix);
            t.setDaemon(true);
            return t;
        };
    }

    /**
     * Determina si una excepción representa indisponibilidad transitoria de la base de datos PostgreSQL.
     */
    public boolean isTransientDatabaseException(Throwable ex) {
        if (ex == null) {
            return false;
        }
        Throwable current = ex;
        while (current != null) {
            if (current instanceof CannotGetJdbcConnectionException
                    || current instanceof CannotCreateTransactionException
                    || current instanceof DataAccessResourceFailureException
                    || current instanceof TransientDataAccessException
                    || current instanceof ConnectException
                    || current instanceof SocketException
                    || current instanceof SocketTimeoutException
                    || current instanceof SQLTransientException
                    || current instanceof SQLRecoverableException) {
                return true;
            }

            if (current instanceof SQLException sqle) {
                String sqlState = sqle.getSQLState();
                if (sqlState != null) {
                    if (sqlState.startsWith("08")      // Connection Exception
                            || sqlState.startsWith("57P")  // Operator Intervention (admin shutdown, etc.)
                            || sqlState.startsWith("53")   // Insufficient resources (too many connections)
                            || "40001".equals(sqlState)    // Serialization failure
                            || "40P01".equals(sqlState)) { // Deadlock
                        return true;
                    }
                }
                String msg = sqle.getMessage();
                if (msg != null) {
                    String lower = msg.toLowerCase();
                    if (lower.contains("connection refused")
                            || lower.contains("connection reset")
                            || lower.contains("connection to")
                            || lower.contains("attempt failed")
                            || lower.contains("terminating connection")
                            || lower.contains("shutting down")
                            || lower.contains("starting up")
                            || lower.contains("broken pipe")) {
                        return true;
                    }
                }
            }

            String msg = current.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase();
                if (lower.contains("connection is not available")
                        || lower.contains("connection refused")
                        || lower.contains("connection reset")
                        || lower.contains("the connection attempt failed")
                        || (lower.contains("hikaripool") && lower.contains("timeout"))) {
                    return true;
                }
            }

            current = current.getCause();
        }
        return false;
    }

    /**
     * Notifica un fallo de base de datos en TX-1.
     * Garantiza exclusión mutua: sólo el primer hilo inicia el ciclo de suspensión y backoff.
     */
    public void notificarFalloBaseDatos(Throwable ex) {
        if (!properties.isEnabled()) {
            log.warn("Protección de listener deshabilitada por configuración. No se suspende el listener.");
            return;
        }

        // Marcar suspended inmediatamente para que entregas en vuelo concurrentes se rechacen sin consultar BD
        suspended.set(true);

        // Exclusión mutua: un único hilo programa la suspensión y el scheduler
        if (!handlingOutage.compareAndSet(false, true)) {
            log.debug("Indisponibilidad de PostgreSQL ya está siendo gestionada por otro hilo.");
            return;
        }

        int failureIndex = consecutiveFailures.getAndIncrement();
        long delayMs = calcularBackoff(failureIndex);
        ultimoBackoffCalculadoMs.set(delayMs);

        log.warn("Activando protección de listener por indisponibilidad de PostgreSQL (fase de fallo {}). " +
                 "Deteniendo recepción y programando intento de reactivación en {} ms. Detalle: {}",
                failureIndex + 1, delayMs, ex != null ? ex.getMessage() : "Desconocida");

        // Detener el listener container de forma asíncrona para evitar deadlocks con onMessage
        asyncStopExecutor.execute(() -> {
            detenerListenerContainer();
            scheduler.schedule(this::intentarRecuperacion, delayMs, TimeUnit.MILLISECONDS);
        });
    }

    /**
     * Notifica el procesamiento exitoso de TX-1, restableciendo el estado normal y los contadores.
     */
    public void notificarExito() {
        int prev = consecutiveFailures.getAndSet(0);
        suspended.set(false);
        handlingOutage.set(false);
        if (prev > 0) {
            log.info("Recuperación de PostgreSQL confirmada tras {} fallos previos. Contador restablecido a 0.", prev);
        }
    }

    /**
     * Tarea programada para verificar la disponibilidad de PostgreSQL y reactivar el listener.
     */
    public void intentarRecuperacion() {
        log.info("Verificando disponibilidad de PostgreSQL para reactivación del listener [{}]...", listenerId);
        boolean dbAvailable = isDatabaseAvailable();

        if (dbAvailable) {
            log.info("PostgreSQL se encuentra disponible. Reactivando listener container [{}]...", listenerId);
            try {
                MessageListenerContainer container = registry.getListenerContainer(listenerId);
                if (container != null && !container.isRunning()) {
                    container.start();
                    log.info("Listener container [{}] reactivado exitosamente.", listenerId);
                }
                suspended.set(false);
                handlingOutage.set(false);
            } catch (Exception e) {
                log.error("Error al reactivar el listener container [{}]: {}", listenerId, e.getMessage(), e);
                // Si la reactivación falló, reprogramar con backoff adicional
                handlingOutage.set(true);
                suspended.set(true);
                int nextIndex = consecutiveFailures.getAndIncrement();
                long nextDelay = calcularBackoff(nextIndex);
                ultimoBackoffCalculadoMs.set(nextDelay);
                scheduler.schedule(this::intentarRecuperacion, nextDelay, TimeUnit.MILLISECONDS);
            }
        } else {
            int nextIndex = consecutiveFailures.getAndIncrement();
            long nextDelay = calcularBackoff(nextIndex);
            ultimoBackoffCalculadoMs.set(nextDelay);
            log.warn("PostgreSQL continúa indisponible. Listener [{}] permanece detenido. Próximo intento en {} ms (fase {}).",
                    listenerId, nextDelay, nextIndex + 1);
            scheduler.schedule(this::intentarRecuperacion, nextDelay, TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Comprueba la disponibilidad física de PostgreSQL mediante un ping acotado en tiempo.
     */
    public boolean isDatabaseAvailable() {
        try {
            Future<Boolean> future = pingExecutor.submit(() -> {
                try (Connection conn = dataSource.getConnection()) {
                    return conn.isValid(1);
                }
            });
            return future.get(properties.getPingTimeoutMs(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException te) {
            log.debug("Timeout al verificar conectividad con PostgreSQL (> {} ms)", properties.getPingTimeoutMs());
            return false;
        } catch (Exception e) {
            log.debug("Comprobación de conectividad a PostgreSQL falló: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Calcula el backoff progresivo con jitter según el índice de fallo.
     */
    public long calcularBackoff(int failureIndex) {
        long initialMs = properties.getInitialIntervalMs();
        double mult = properties.getMultiplier();
        long maxMs = properties.getMaxIntervalMs();
        double jitter = properties.getJitterRatio();

        double calculated = initialMs * Math.pow(mult, failureIndex);
        long baseDelay = Math.min(maxMs, Math.round(calculated));

        if (jitter <= 0.0) {
            return baseDelay;
        }

        double range = baseDelay * jitter;
        double randomOffset = (ThreadLocalRandom.current().nextDouble() * 2.0 - 1.0) * range;
        long actualDelay = Math.round(baseDelay + randomOffset);

        long minAllowed = Math.max(50L, Math.round(initialMs * (1.0 - jitter)));
        return Math.max(minAllowed, Math.min(maxMs, actualDelay));
    }

    private void detenerListenerContainer() {
        try {
            MessageListenerContainer container = registry.getListenerContainer(listenerId);
            if (container != null && container.isRunning()) {
                container.stop();
                log.info("Listener container [{}] detenido exitosamente por protección.", listenerId);
            } else if (container == null) {
                log.warn("Listener container [{}] no encontrado en el registro.", listenerId);
            }
        } catch (Exception e) {
            log.error("Error al detener el listener container [{}]: {}", listenerId, e.getMessage(), e);
        }
    }

    public boolean isSuspended() {
        return suspended.get();
    }

    public boolean isHandlingOutage() {
        return handlingOutage.get();
    }

    public int getConsecutiveFailures() {
        return consecutiveFailures.get();
    }

    public long getUltimoBackoffCalculadoMs() {
        return ultimoBackoffCalculadoMs.get();
    }

    public String getListenerId() {
        return listenerId;
    }

    public void setListenerId(String listenerId) {
        this.listenerId = listenerId;
    }

    @PreDestroy
    public void destroy() {
        log.info("Cerrando servicios ejecutores de ListenerProtectionService...");
        scheduler.shutdownNow();
        asyncStopExecutor.shutdownNow();
        pingExecutor.shutdownNow();
    }
}
