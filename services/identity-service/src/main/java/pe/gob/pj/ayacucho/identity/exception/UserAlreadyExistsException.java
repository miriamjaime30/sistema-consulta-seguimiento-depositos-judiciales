package pe.gob.pj.ayacucho.identity.exception;

/**
 * Excepción lanzada cuando se intenta crear o actualizar un usuario cuyo username o correo
 * ya se encuentra registrado (violación de unicidad case-insensitive, H-ID11-04).
 * Mapeada a HTTP 409 Conflict bajo RFC 7807 (TASK-ID-15).
 */
public class UserAlreadyExistsException extends RuntimeException {

    public UserAlreadyExistsException(String message) {
        super(message);
    }
}
