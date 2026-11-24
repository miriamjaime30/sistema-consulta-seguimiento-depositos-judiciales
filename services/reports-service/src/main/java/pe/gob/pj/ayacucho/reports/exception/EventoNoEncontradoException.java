package pe.gob.pj.ayacucho.reports.exception;

import java.util.UUID;

/**
 * Lanzada cuando no se localiza información de procesamiento para un eventId específico.
 */
public class EventoNoEncontradoException extends RuntimeException {

    private final UUID eventId;

    public EventoNoEncontradoException(UUID eventId) {
        super("No se encontró información operacional para el evento con ID " + eventId + " en reports-service.");
        this.eventId = eventId;
    }

    public UUID getEventId() {
        return eventId;
    }
}
