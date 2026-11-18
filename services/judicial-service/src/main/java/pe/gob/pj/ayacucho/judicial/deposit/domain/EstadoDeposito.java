package pe.gob.pj.ayacucho.judicial.deposit.domain;

/**
 * Estados provisionales para el depósito judicial conforme a DT-02 y Sección 7.4 de TASK-JUD-02.
 * NOTA DE ARQUITECTURA: Catálogo provisional sujeto a validación institucional por la CSJ Ayacucho.
 */
public enum EstadoDeposito {
    PENDIENTE_PROVEIDO,
    DISPONIBLE_COBRO,
    COBRADO_TOTAL,
    OBSERVADO,
    ANULADO;

    /**
     * Determina si el estado es terminal (inmutable para nuevas transiciones ordinarias).
     */
    public boolean isTerminal() {
        return this == COBRADO_TOTAL || this == ANULADO;
    }

    /**
     * Valida si la transición desde el estado actual hacia el nuevo estado es lícita.
     */
    public boolean puedeTransicionarHacia(EstadoDeposito destino) {
        if (this == destino) {
            return true;
        }
        if (this.isTerminal()) {
            return false;
        }
        return switch (this) {
            case PENDIENTE_PROVEIDO -> destino == DISPONIBLE_COBRO || destino == OBSERVADO || destino == ANULADO;
            case DISPONIBLE_COBRO -> destino == COBRADO_TOTAL || destino == OBSERVADO || destino == ANULADO;
            case OBSERVADO -> destino == PENDIENTE_PROVEIDO || destino == DISPONIBLE_COBRO || destino == ANULADO;
            default -> false;
        };
    }
}
