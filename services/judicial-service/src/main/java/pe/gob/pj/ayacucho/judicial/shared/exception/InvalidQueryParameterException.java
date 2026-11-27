package pe.gob.pj.ayacucho.judicial.shared.exception;

/**
 * Se lanza con HTTP 400 Bad Request cuando un parámetro de consulta (por ejemplo {@code sort})
 * incumple la lista blanca permitida.
 */
public class InvalidQueryParameterException extends RuntimeException {

    public InvalidQueryParameterException(String message) {
        super(message);
    }
}
