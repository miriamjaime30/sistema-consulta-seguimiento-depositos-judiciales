package pe.gob.pj.ayacucho.identity.exception;

/**
 * Excepción lanzada cuando se intenta asignar o consultar un rol inexistente en el catálogo.
 * Mapeada a HTTP 404 Not Found bajo RFC 7807 (TASK-ID-15).
 */
public class RoleNotFoundException extends RuntimeException {

    public RoleNotFoundException(String message) {
        super(message);
    }
}
