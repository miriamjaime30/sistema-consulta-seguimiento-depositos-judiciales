package pe.gob.pj.ayacucho.judicial.shared.exception;

/**
 * Se lanza con HTTP 404 Not Found uniforme cuando un expediente, depósito o historial
 * consultado desde el portal del beneficiario no existe, pertenece a otro beneficiario,
 * carece de asociación vigente autorizada o no posee publicación validada.
 */
public class RecursoBeneficiarioNotFoundException extends RuntimeException {

    public RecursoBeneficiarioNotFoundException() {
        super("El recurso solicitado no existe o no está disponible para su consulta.");
    }
}
