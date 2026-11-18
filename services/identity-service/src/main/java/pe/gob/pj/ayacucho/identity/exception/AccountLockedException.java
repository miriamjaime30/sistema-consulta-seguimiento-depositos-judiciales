package pe.gob.pj.ayacucho.identity.exception;

/**
 * Excepción lanzada cuando un identificador o cuenta se encuentra temporalmente bloqueado
 * por haber alcanzado el umbral distribuido de intentos fallidos en Redis (HTTP 423 Locked).
 * <p>
 * Conforme a TASK-ID-11, RF-01 (CA-01.3), OBS-04 y RNF-SEC-06, su mensaje debe ser
 * genérico y nunca revelar si la cuenta existe, claves internas de Redis ni tiempos exactos.
 */
public class AccountLockedException extends RuntimeException {

    public AccountLockedException(String message) {
        super(message);
    }
}
