package pe.gob.pj.ayacucho.judicial.shared.exception;

/**
 * Se lanza con HTTP 409 Conflict cuando una cuenta de usuario de Identity Service
 * ya se encuentra vinculada a otro beneficiario (relación 1:1 en {@code beneficiario.id_usuario}).
 */
public class UsuarioYaVinculadoException extends RuntimeException {

    public UsuarioYaVinculadoException(String message) {
        super(message);
    }
}
