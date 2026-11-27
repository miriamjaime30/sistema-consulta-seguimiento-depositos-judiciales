package pe.gob.pj.ayacucho.judicial.shared.exception;

/**
 * Se lanza con HTTP 403 Forbidden cuando el usuario autenticado con rol {@code BENEFICIARIO}
 * no tiene una cuenta de beneficiario vinculada mediante {@code beneficiario.id_usuario}.
 */
public class BeneficiarioNoVinculadoException extends RuntimeException {

    public BeneficiarioNoVinculadoException() {
        super("Su cuenta no se encuentra vinculada a un registro de beneficiario habilitado.");
    }
}
