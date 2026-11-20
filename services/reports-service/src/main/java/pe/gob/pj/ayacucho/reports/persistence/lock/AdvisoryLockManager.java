package pe.gob.pj.ayacucho.reports.persistence.lock;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Coordinador del protocolo de Advisory Locks transaccionales en PostgreSQL.
 * <p>
 * Protocolo obligatorio:
 * <ul>
 *   <li>L1 Compartido para escritores: {@code pg_advisory_xact_lock_shared(918273, 1)}</li>
 *   <li>L1 Exclusivo para operaciones globales: {@code pg_advisory_xact_lock(918273, 1)}</li>
 *   <li>L2 Lock de corte de generación: {@code pg_advisory_xact_lock(918273, 2)}</li>
 * </ul>
 * Orden uniforme para prevenir deadlocks: Siempre adquirir L1 antes de L2.
 */
@Component
public class AdvisoryLockManager {

    public static final long LOCK_NAMESPACE = 918273L;
    public static final int L1_KEY = 1;
    public static final int L2_KEY = 2;

    private final JdbcTemplate jdbcTemplate;

    public AdvisoryLockManager(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Adquiere el lock compartido L1 para escritores transaccionales coordinados.
     */
    public void acquireWriterSharedLock() {
        jdbcTemplate.execute("SELECT reports.fn_adquirir_lock_escritor_compartido()");
    }

    /**
     * Adquiere el lock exclusivo L1 para operaciones globales de mantenimiento o fencing global.
     * Bloquea a todos los escritores concurrentes hasta que finalice la transacción.
     */
    public void acquireExclusiveGlobalLock() {
        jdbcTemplate.execute("SELECT reports.fn_adquirir_lock_exclusivo_global()");
    }

    /**
     * Adquiere el lock de corte L2 respetando el orden uniforme (adquiriendo L1 exclusivo primero si es corte global).
     */
    public void acquireCutoverLock() {
        jdbcTemplate.execute("SELECT reports.fn_adquirir_lock_corte()");
    }
}
