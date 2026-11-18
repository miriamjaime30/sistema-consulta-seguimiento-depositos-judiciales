package pe.gob.pj.ayacucho.judicial.shared.exception;

public class BeneficiarioNotFoundException extends RuntimeException {
    public BeneficiarioNotFoundException(Long id) {
        super("Beneficiario no encontrado con id: " + id);
    }
    public BeneficiarioNotFoundException(String campo, String valor) {
        super("Beneficiario no encontrado con " + campo + ": [DATO_PROTEGIDO]");
    }
}
