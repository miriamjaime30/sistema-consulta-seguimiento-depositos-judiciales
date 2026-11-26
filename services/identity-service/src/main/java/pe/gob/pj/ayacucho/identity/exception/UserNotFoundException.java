package pe.gob.pj.ayacucho.identity.exception;

/**
 * Excepción lanzada cuando un usuario solicitado por su ID o username no existe en el sistema.
 * Mapeada a HTTP 404 Not Found bajo RFC 7807 (TASK-ID-15).
 */
public class UserNotFoundException extends RuntimeException {

    public UserNotFoundException(String message) {
        super(message);
    }
}
