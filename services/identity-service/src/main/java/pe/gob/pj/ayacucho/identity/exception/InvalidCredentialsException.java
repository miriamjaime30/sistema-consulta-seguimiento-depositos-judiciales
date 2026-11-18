package pe.gob.pj.ayacucho.identity.exception;

/**
 * Excepción lanzada cuando las credenciales de autenticación son incorrectas
 * (identificador inexistente o contraseña errónea).
 * <p>
 * Conforme a TASK-ID-11, RF-01 (CA-01.2) y RNF-SEC-06, su mensaje debe ser
 * estrictamente genérico para impedir la enumeración de cuentas y nunca incluir
 * identificadores, contraseñas ni contadores de intentos.
 */
public class InvalidCredentialsException extends RuntimeException {

    public InvalidCredentialsException(String message) {
        super(message);
    }
}
