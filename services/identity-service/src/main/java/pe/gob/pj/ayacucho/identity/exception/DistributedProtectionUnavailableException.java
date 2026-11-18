package pe.gob.pj.ayacucho.identity.exception;

/**
 * Excepción lanzada cuando el servicio distribuido de protección contra fuerza bruta
 * respaldado por Redis no se encuentra disponible, pierde conectividad o devuelve un
 * estado inconsistente (política estricta Fail-Closed).
 * <p>
 * Conforme a TASK-ID-10, RF-01 (CA-01.4), OBS-04 y al tratamiento HTTP 503 Service Unavailable
 * bajo RFC 7807 previsto para TASK-ID-18.
 * <p>
 * Seguridad (RNF-SEC-06): Por diseño estricto, el mensaje de esta excepción nunca debe
 * contener nombres de usuario, correos electrónicos, claves de Redis, contraseñas,
 * tokens ni trazas crudas del conector subyacente.
 */
public class DistributedProtectionUnavailableException extends RuntimeException {

    public DistributedProtectionUnavailableException(String message) {
        super(message);
    }

    public DistributedProtectionUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
