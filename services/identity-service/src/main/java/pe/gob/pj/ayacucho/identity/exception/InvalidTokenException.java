package pe.gob.pj.ayacucho.identity.exception;

/**
 * Excepción lanzada cuando un token JWT o Refresh Token es inválido, ha expirado,
 * posee firma incorrecta o presenta formato mal formado.
 * <p>
 * Conforme a CA-01.2, CA-03.3, DT-07 y RFC 7807.
 * <p>
 * Seguridad: Por diseño estricto (RNF-SEC-06), el mensaje de error no debe contener
 * tokens en texto plano, hashes criptográficos ni información sensible.
 */
public class InvalidTokenException extends RuntimeException {

    public InvalidTokenException(String message) {
        super(message);
    }

    public InvalidTokenException(String message, Throwable cause) {
        super(message, cause);
    }
}
