package pe.gob.pj.ayacucho.judicial.shared.exception;

/**
 * TASK-77H (P1-2): operación temporalmente suspendida por una regla de integridad.
 * <p>
 * Hereda de {@link EstadoInvalidoException} para responder 422 (regla de negocio no cumplida) con el manejador
 * global existente, sin rutas de error nuevas.
 */
public class OperacionSuspendidaException extends EstadoInvalidoException {
    public OperacionSuspendidaException(String mensaje) {
        super(mensaje);
    }
}
