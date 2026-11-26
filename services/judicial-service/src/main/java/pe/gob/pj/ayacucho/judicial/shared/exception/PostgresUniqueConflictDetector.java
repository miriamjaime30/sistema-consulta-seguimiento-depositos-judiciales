package pe.gob.pj.ayacucho.judicial.shared.exception;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Clasificador estructurado de conflictos de integridad para {@code deposito_judicial.numero_deposito}.
 *
 * <p>Prioriza evidencia JDBC/Hibernate ({@code SQLSTATE 23505} y nombre exacto de restricción
 * {@code deposito_judicial_numero_deposito_key}) para evitar falsos positivos ante errores
 * {@code NOT NULL} ({@code 23502}), {@code CHECK} ({@code 23514}) o mensajes que solo
 * mencionen el nombre de la columna {@code numero_deposito}.
 */
public final class PostgresUniqueConflictDetector {

    private static final String SQLSTATE_UNIQUE_VIOLATION = "23505";
    private static final String CONSTRAINT_DEPOSITO_NUMERO_UNIQUE = "deposito_judicial_numero_deposito_key";

    private PostgresUniqueConflictDetector() {
    }

    public static boolean isDepositoNumeroUniqueViolation(DataIntegrityViolationException ex) {
        if (ex == null) {
            return false;
        }

        boolean hasAnySqlState = false;
        boolean hasUniqueSqlState = false;
        boolean hasNonUniqueSqlState = false;
        String exactConstraintName = null;
        List<String> messages = new ArrayList<>();

        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = ex;
        while (current != null && visited.add(current)) {
            if (current.getMessage() != null && !current.getMessage().isBlank()) {
                messages.add(current.getMessage().toLowerCase(Locale.ROOT));
            }
            if (current instanceof ConstraintViolationException cve) {
                if (cve.getConstraintName() != null && !cve.getConstraintName().isBlank()) {
                    String normalized = normalizeConstraintName(cve.getConstraintName());
                    if (CONSTRAINT_DEPOSITO_NUMERO_UNIQUE.equals(normalized)) {
                        exactConstraintName = normalized;
                    }
                }
                SQLException embeddedSql = cve.getSQLException();
                if (embeddedSql != null) {
                    SqlStateSummary summary = inspectSqlExceptionChain(embeddedSql, messages);
                    hasAnySqlState |= summary.hasAnySqlState;
                    hasUniqueSqlState |= summary.hasUniqueSqlState;
                    hasNonUniqueSqlState |= summary.hasNonUniqueSqlState;
                }
            } else if (current instanceof SQLException sqlEx) {
                SqlStateSummary summary = inspectSqlExceptionChain(sqlEx, messages);
                hasAnySqlState |= summary.hasAnySqlState;
                hasUniqueSqlState |= summary.hasUniqueSqlState;
                hasNonUniqueSqlState |= summary.hasNonUniqueSqlState;
            }
            current = current.getCause();
        }

        if (hasAnySqlState) {
            if (hasNonUniqueSqlState || !hasUniqueSqlState) {
                return false;
            }
            if (CONSTRAINT_DEPOSITO_NUMERO_UNIQUE.equals(exactConstraintName)) {
                return true;
            }
            return containsExactConstraintOrColumn(messages);
        }

        if (containsExplicitNonUniqueMarker(messages)) {
            return false;
        }
        if (CONSTRAINT_DEPOSITO_NUMERO_UNIQUE.equals(exactConstraintName)) {
            return true;
        }
        if (messages.stream().anyMatch(m -> m.contains(CONSTRAINT_DEPOSITO_NUMERO_UNIQUE))) {
            return true;
        }
        return messages.stream().anyMatch(m -> m.contains("numero_deposito"))
            && containsUnambiguousUniqueMarker(messages);
    }

    private static SqlStateSummary inspectSqlExceptionChain(SQLException root, List<String> messages) {
        boolean hasAny = false;
        boolean hasUnique = false;
        boolean hasNonUnique = false;
        SQLException current = root;
        int guard = 0;
        while (current != null && guard++ < 16) {
            if (current.getMessage() != null && !current.getMessage().isBlank()) {
                messages.add(current.getMessage().toLowerCase(Locale.ROOT));
            }
            String state = current.getSQLState();
            if (state != null && !state.isBlank()) {
                hasAny = true;
                if (SQLSTATE_UNIQUE_VIOLATION.equals(state.trim())) {
                    hasUnique = true;
                } else {
                    hasNonUnique = true;
                }
            }
            current = current.getNextException();
        }
        return new SqlStateSummary(hasAny, hasUnique, hasNonUnique);
    }

    private static String normalizeConstraintName(String raw) {
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        int lastDot = lower.lastIndexOf('.');
        return lastDot >= 0 && lastDot + 1 < lower.length() ? lower.substring(lastDot + 1) : lower;
    }

    private static boolean containsExactConstraintOrColumn(List<String> messages) {
        return messages.stream().anyMatch(
            m -> m.contains(CONSTRAINT_DEPOSITO_NUMERO_UNIQUE) || m.contains("numero_deposito"));
    }

    private static boolean containsExplicitNonUniqueMarker(List<String> messages) {
        return messages.stream().anyMatch(m ->
            m.contains("23502")
                || m.contains("23514")
                || m.contains("23503")
                || m.contains("null value in column")
                || m.contains("violates not-null")
                || m.contains("not-null constraint")
                || m.contains("violates check")
                || m.contains("check constraint")
                || m.contains("violates foreign key"));
    }

    private static boolean containsUnambiguousUniqueMarker(List<String> messages) {
        return messages.stream().anyMatch(m ->
            m.contains(SQLSTATE_UNIQUE_VIOLATION)
                || m.contains("duplicate key")
                || m.contains("unique constraint")
                || m.contains("violates unique")
                || m.contains("unique index"));
    }

    private record SqlStateSummary(
        boolean hasAnySqlState,
        boolean hasUniqueSqlState,
        boolean hasNonUniqueSqlState
    ) {}
}
