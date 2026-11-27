package pe.gob.pj.ayacucho.judicial.shared.exception;

/**
 * Se lanza con HTTP 409 Conflict cuando un beneficiario ya tiene una cuenta vinculada
 * o cuando la precondición de cuenta vinculada actual ({@code idUsuarioActualEsperado})
 * no coincide con el estado persistido bajo bloqueo pesimista.
 */
public class BeneficiarioYaVinculadoException extends RuntimeException {

    public BeneficiarioYaVinculadoException(String message) {
        super(message);
    }
}
