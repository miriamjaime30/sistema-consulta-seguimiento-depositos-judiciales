package pe.gob.pj.ayacucho.judicial.shared.exception;

/**
 * Excepción lanzada cuando no existe una asociación beneficiario-expediente para el ID indicado.
 * Mapeada a HTTP 404 Not Found.
 */
public class AsociacionNotFoundException extends RuntimeException {

    public AsociacionNotFoundException(Long idRelacion) {
        super("Asociación no encontrada con id: " + idRelacion);
    }

    public AsociacionNotFoundException(String message) {
        super(message);
    }
}
