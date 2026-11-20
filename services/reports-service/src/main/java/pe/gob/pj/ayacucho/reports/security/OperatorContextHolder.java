package pe.gob.pj.ayacucho.reports.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Administrador de identidad del operador autenticado.
 * <p>
 * Regla TASK-JUD-06-E-02-FIX-01:
 * Ciclo de vida seguro del contexto ThreadLocal:
 * <ul>
 *   <li>Captura y restauración garantizada del contexto previo mediante bloque {@code finally}.</li>
 *   <li>Aislamiento estricto de hilos del pool para prevenir contaminación residual entre solicitudes.</li>
 *   <li>Soporte de contextos anidados con restauración exacta del operador exterior.</li>
 *   <li>Propagación explícita a fronteras transaccionales independientes (REQUIRES_NEW).</li>
 * </ul>
 */
@Component
public class OperatorContextHolder {

    private static final ThreadLocal<UUID> CURRENT_OPERATOR = new ThreadLocal<>();

    private final JdbcTemplate jdbcTemplate;

    public OperatorContextHolder(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Establece el operador actual en el contexto de este hilo.
     * Si {@code operatorId} es {@code null}, limpia la entrada del ThreadLocal.
     */
    public static void setOperator(UUID operatorId) {
        if (operatorId != null) {
            CURRENT_OPERATOR.set(operatorId);
        } else {
            CURRENT_OPERATOR.remove();
        }
    }

    /**
     * Obtiene el operador actual del contexto del hilo.
     *
     * @return UUID del operador o {@code null} si no hay operador en contexto.
     */
    public static UUID getOperator() {
        return CURRENT_OPERATOR.get();
    }

    /**
     * Restaura de forma segura el contexto previo capturado.
     * Si {@code previousOperatorId} es {@code null}, elimina el valor del ThreadLocal
     * previniendo cualquier fuga hacia ejecuciones posteriores en hilos reutilizados.
     *
     * @param previousOperatorId UUID previo a restaurar o {@code null}.
     */
    public static void restore(UUID previousOperatorId) {
        if (previousOperatorId != null) {
            CURRENT_OPERATOR.set(previousOperatorId);
        } else {
            CURRENT_OPERATOR.remove();
        }
    }

    /**
     * Limpia completamente el contexto de este hilo.
     */
    public static void clear() {
        CURRENT_OPERATOR.remove();
    }

    /**
     * Ejecuta una acción dentro del ámbito de un operador específico,
     * garantizando la restauración del contexto anterior al finalizar.
     */
    public static <T> T withOperator(UUID operatorId, Supplier<T> action) {
        UUID previous = getOperator();
        try {
            setOperator(operatorId);
            return action.get();
        } finally {
            restore(previous);
        }
    }

    /**
     * Ejecuta una tarea Runnable dentro del ámbito de un operador específico,
     * garantizando la restauración del contexto anterior al finalizar.
     */
    public static void runWithOperator(UUID operatorId, Runnable action) {
        UUID previous = getOperator();
        try {
            setOperator(operatorId);
            action.run();
        } finally {
            restore(previous);
        }
    }

    /**
     * Ámbito de operador AutoCloseable para uso con try-with-resources.
     */
    public static class OperatorScope implements AutoCloseable {
        private final UUID previousOperator;

        public OperatorScope(UUID newOperator) {
            this.previousOperator = OperatorContextHolder.getOperator();
            OperatorContextHolder.setOperator(newOperator);
        }

        public UUID getPreviousOperator() {
            return previousOperator;
        }

        @Override
        public void close() {
            OperatorContextHolder.restore(previousOperator);
        }
    }

    /**
     * Abre un nuevo ámbito de operador con cierre automático al finalizar el bloque try-with-resources.
     */
    public static OperatorScope openScope(UUID operatorId) {
        return new OperatorScope(operatorId);
    }

    /**
     * Establece transaccionalmente la variable de sesión LOCAL app.current_operator_id
     * en la conexión PostgreSQL activa de la transacción actual.
     */
    public void applyCurrentOperatorToSession() {
        UUID operatorId = CURRENT_OPERATOR.get();
        if (operatorId != null) {
            jdbcTemplate.execute("SET LOCAL app.current_operator_id = '" + operatorId + "'");
        }
    }
}
