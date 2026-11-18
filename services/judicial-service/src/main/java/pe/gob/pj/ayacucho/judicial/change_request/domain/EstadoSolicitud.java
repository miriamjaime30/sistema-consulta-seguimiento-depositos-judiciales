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

    public boolean puedeTransicionarHacia(EstadoSolicitud destino) {
        if (this == destino) {
            return true;
        }
        if (this.isTerminal()) {
            return false;
        }
        return switch (this) {
            case PENDIENTE -> destino == APROBADA || destino == OBSERVADA || destino == RECHAZADA;
            case OBSERVADA -> destino == PENDIENTE || destino == RECHAZADA;
            default -> false;
        };
    }
}
