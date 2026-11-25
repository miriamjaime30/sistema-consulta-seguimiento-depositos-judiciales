package pe.gob.pj.ayacucho.judicial.shared.exception;

/**
 * Excepción lanzada cuando ya existe una solicitud de revocación abierta (PENDIENTE u OBSERVADA)
 * para la misma asociación beneficiario-expediente.
 * Mapeada a HTTP 409 Conflict.
 */
public class SolicitudDuplicadaException extends RuntimeException {

    public SolicitudDuplicadaException(Long idRelacion) {
        super("Ya existe una solicitud de revocación abierta para la asociación id=" + idRelacion);
    }

    public SolicitudDuplicadaException(String message) {
        super(message);
    }
}
