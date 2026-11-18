package pe.gob.pj.ayacucho.judicial.shared.exception;

public class SolicitudNotFoundException extends RuntimeException {
    public SolicitudNotFoundException(Long id) {
        super("Solicitud de cambio no encontrada con id: " + id);
    }
}
