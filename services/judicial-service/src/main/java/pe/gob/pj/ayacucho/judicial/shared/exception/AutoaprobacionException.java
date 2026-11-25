package pe.gob.pj.ayacucho.judicial.shared.exception;

public class AutoaprobacionException extends RuntimeException {
    public AutoaprobacionException() {
        super("El usuario validador no puede ser el mismo que registró la solicitud (principio cuatro ojos)");
    }

    public AutoaprobacionException(String mensaje) {
        super(mensaje);
    }
}
