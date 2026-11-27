package pe.gob.pj.ayacucho.judicial.report.service;

public class ReporteConcurrenciaExcedidaException extends RuntimeException {
    public ReporteConcurrenciaExcedidaException() {
        super("La generación de reportes está temporalmente ocupada");
    }
}
