package pe.gob.pj.ayacucho.reports.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Administrador de identidad del operador autenticado.
 * <p>
 * Regla TASK-JUD-06-E-02-IMPLEMENT-02:
 * La identidad procede del backend tras validar el JWT (claim 'sub').
 * Se establece transaccionalmente en PostgreSQL mediante:
 * {@code SET LOCAL app.current_operator_id = '<uuid>'}
 * <p>
 * Límite de confianza:
 * SESSION_USER representa el usuario técnico de conexión ('reports_app').
 * La variable GUC personalizada no reemplaza la autenticación del backend,
 * sino que transmite el identificador verificado a los triggers y funciones de auditoría.
 */
@Component
public class OperatorContextHolder {

    private static final ThreadLocal<UUID> CURRENT_OPERATOR = new ThreadLocal<>();

    private final JdbcTemplate jdbcTemplate;

    public OperatorContextHolder(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public static void setOperator(UUID operatorId) {
        CURRENT_OPERATOR.set(operatorId);
    }

    public static UUID getOperator() {
        return CURRENT_OPERATOR.get();
    }

    public static void clear() {
        CURRENT_OPERATOR.remove();
    }

    /**
     * Establece transaccionalmente la variable de sesión LOCAL app.current_operator_id.
     */
    public void applyCurrentOperatorToSession() {
        UUID operatorId = CURRENT_OPERATOR.get();
        if (operatorId != null) {
            jdbcTemplate.execute("SET LOCAL app.current_operator_id = '" + operatorId + "'");
        }
    }
}
