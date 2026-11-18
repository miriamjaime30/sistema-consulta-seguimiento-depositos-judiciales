package pe.gob.pj.ayacucho.judicial.shared.exception;

public class ExpedienteNotFoundException extends RuntimeException {
    public ExpedienteNotFoundException(Long id) {
        super("Expediente no encontrado con id: " + id);
    }
    public ExpedienteNotFoundException(String numeroExpediente) {
        super("Expediente no encontrado con número: " + numeroExpediente);
    }
}
