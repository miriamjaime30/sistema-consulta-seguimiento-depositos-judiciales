package pe.gob.pj.ayacucho.reports.persistence.inbox;

/**
 * Resultado de la invocación de fn_registrar_fallo_transitorio_inbox.
 */
public record TransientFailureResult(
        String resultado,
        int intentos,
        String estadoInbox
) {
    public boolean isReintentoProgramado() {
        return "REINTENTO_PROGRAMADO".equals(resultado);
    }

    public boolean isMaxIntentosExcedido() {
        return "MAX_INTENTOS_EXCEDIDO".equals(resultado);
    }

    public boolean isFenceConflict() {
        return "FENCE_CONFLICT".equals(resultado);
    }
}
