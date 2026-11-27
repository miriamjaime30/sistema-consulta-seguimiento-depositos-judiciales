package pe.gob.pj.ayacucho.judicial.report.service;

public class ReporteLimiteExcedidoException extends RuntimeException {
    public ReporteLimiteExcedidoException() {
        super("El reporte supera los límites de tamaño o registros permitidos");
    }
}
