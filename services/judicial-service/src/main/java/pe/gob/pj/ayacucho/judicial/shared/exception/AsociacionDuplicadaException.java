package pe.gob.pj.ayacucho.judicial.shared.exception;

public class AsociacionDuplicadaException extends RuntimeException {
    public AsociacionDuplicadaException(Long idBeneficiario, Long idExpediente) {
        super("Ya existe una asociación ACTIVA entre el beneficiario y el expediente id=" + idExpediente);
    }
}
