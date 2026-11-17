package pe.gob.pj.ayacucho.identity.exception;

/**
 * Excepción lanzada cuando se detecta un intento de reutilización de un refresh token
 * previamente revocado, indicando un posible compromiso de seguridad de la sesión.
 * <p>
 * Conforme a CA-03.2, DT-07 y RFC 6819 §5.2.2.3.
 * <p>
 * Seguridad: Por diseño estricto (RNF-SEC-06), el mensaje de error no debe contener
 * tokens en texto plano, hashes criptográficos ni información sensible.
 */
public class TokenCompromisedException extends RuntimeException {

    public TokenCompromisedException(String message) {
        super(message);
    }

    public TokenCompromisedException(String message, Throwable cause) {
        super(message, cause);
    }
}
