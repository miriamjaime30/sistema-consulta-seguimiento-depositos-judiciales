package pe.gob.pj.ayacucho.reports.exception;

/**
 * Lanzada cuando no existen eventos registrados para un expediente en reports-service.
 * En cumplimiento de las directivas institucionales, no afirma que el expediente no existe
 * en el Poder Judicial, sino que no hay historial disponible en este microservicio.
 */
public class HistorialNoDisponibleException extends RuntimeException {

    private final Long expedienteId;

    public HistorialNoDisponibleException(Long expedienteId) {
        super("No se encontró historial disponible para el expediente con ID " + expedienteId + " en reports-service.");
        this.expedienteId = expedienteId;
    }

    public Long getExpedienteId() {
        return expedienteId;
    }
}
