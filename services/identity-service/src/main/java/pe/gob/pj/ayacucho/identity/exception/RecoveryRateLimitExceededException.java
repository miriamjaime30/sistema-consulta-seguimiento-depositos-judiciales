package pe.gob.pj.ayacucho.identity.exception;

/**
 * Excepción lanzada cuando se supera el umbral de solicitudes de recuperación o
 * confirmación de contraseña en la ventana temporal distribuida (HTTP 429).
 */
public class RecoveryRateLimitExceededException extends RuntimeException {

    public RecoveryRateLimitExceededException(String message) {
        super(message);
    }
}
