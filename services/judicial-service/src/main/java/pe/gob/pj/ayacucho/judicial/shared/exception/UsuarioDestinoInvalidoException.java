package pe.gob.pj.ayacucho.judicial.shared.exception;

/**
 * Se lanza con HTTP 422 Unprocessable Entity cuando la cuenta destino indicada no cumple
 * los requisitos de elegibilidad para vinculación de beneficiario (inexistente, inactiva,
 * sin rol BENEFICIARIO, con roles híbridos incompatibles o autovinculación del operador).
 */
public class UsuarioDestinoInvalidoException extends RuntimeException {

    public UsuarioDestinoInvalidoException(String message) {
        super(message);
    }
}
