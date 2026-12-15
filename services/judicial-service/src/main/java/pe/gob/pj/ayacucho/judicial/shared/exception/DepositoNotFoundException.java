package pe.gob.pj.ayacucho.judicial.shared.exception;

public class DepositoNotFoundException extends RuntimeException {
    public DepositoNotFoundException(Long id) {
        super("Depósito judicial no encontrado con id: " + id);
    }

    public DepositoNotFoundException(String numeroDeposito) {
        super("Depósito judicial no encontrado con número: " + numeroDeposito);
    }
}
