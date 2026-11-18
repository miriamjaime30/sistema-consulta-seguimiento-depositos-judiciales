package pe.gob.pj.ayacucho.identity.exception;

/**
 * Excepción lanzada cuando un usuario cuyas credenciales son válidas tiene su cuenta
 * deshabilitada lógicamente ({@code estado = FALSE}), correspondiendo HTTP 403 Forbidden.
 * <p>
 * Conforme a TASK-ID-11, RF-01 (CA-01.5) y RNF-SEC-06.
 */
public class AccountDisabledException extends RuntimeException {

    public AccountDisabledException(String message) {
        super(message);
    }
}
