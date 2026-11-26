package pe.gob.pj.ayacucho.identity.exception;

/**
 * Excepción lanzada cuando una operación viola una regla de negocio del sistema, tal como:
 * <ul>
 *   <li>Intento de auto-desactivación accidental de la cuenta por el propio usuario autenticado.</li>
 *   <li>Intento de desactivar al último administrador activo del sistema.</li>
 *   <li>Intento de revocar el rol ADMINISTRADOR del último administrador activo del sistema.</li>
 * </ul>
 * Mapeada a HTTP 409 Conflict o HTTP 400 Bad Request bajo RFC 7807 (TASK-ID-15).
 */
public class BusinessRuleException extends RuntimeException {

    public BusinessRuleException(String message) {
        super(message);
    }
}
