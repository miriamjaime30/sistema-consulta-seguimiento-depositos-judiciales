package pe.gob.pj.ayacucho.judicial.shared.exception;

/**
 * Se lanza con HTTP 503 Service Unavailable bajo política fail-closed cuando no es posible
 * validar la elegibilidad del usuario destino frente a {@code identity-service}.
 */
public class IdentityServiceUnavailableException extends RuntimeException {

    public IdentityServiceUnavailableException(String message) {
        super(message);
    }

    public IdentityServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
