package pe.gob.pj.ayacucho.judicial.shared.exception;

public class AsociacionNoActivaException extends RuntimeException {
    public AsociacionNoActivaException(Long idBeneficiario, Long idExpediente) {
        super("El beneficiario no tiene una asociación activa y autorizada con el expediente id=" + idExpediente);
    }
    public AsociacionNoActivaException(String mensaje) {
        super(mensaje);
    }
}
