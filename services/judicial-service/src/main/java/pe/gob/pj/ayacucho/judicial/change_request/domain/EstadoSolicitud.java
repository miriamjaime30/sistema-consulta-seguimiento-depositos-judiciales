package pe.gob.pj.ayacucho.judicial.change_request.domain;

/**
 * Estados del flujo de aprobación de solicitudes de cambio (Sección 7.6 de TASK-JUD-02).
 */
public enum EstadoSolicitud {
    PENDIENTE,
    APROBADA,
    OBSERVADA,
    RECHAZADA;

    public boolean isTerminal() {
        return this == APROBADA || this == RECHAZADA;
    }

    /**
     * Valida exclusivamente transiciones reales hacia un nuevo estado.
     * Los estados terminales (APROBADA, RECHAZADA) y la repetición sobre el mismo estado
     * no constituyen transiciones válidas (los reintentos idempotentes se manejan en el servicio).
     */
    public boolean puedeTransicionarHacia(EstadoSolicitud destino) {
        if (destino == null || this.isTerminal() || this == destino) {
            return false;
        }
        return switch (this) {
            case PENDIENTE -> destino == APROBADA || destino == OBSERVADA || destino == RECHAZADA;
            case OBSERVADA -> destino == PENDIENTE || destino == RECHAZADA;
            default -> false;
        };
    }
}
