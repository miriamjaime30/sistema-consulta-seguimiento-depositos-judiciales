package pe.gob.pj.ayacucho.identity.exception;

/**
 * Excepción lanzada cuando un token de recuperación de contraseña no existe, expiró,
 * fue revocado o ya fue consumido.
 */
public class InvalidRecoveryTokenException extends RuntimeException {

    public InvalidRecoveryTokenException(String message) {
        super(message);
    }
}
