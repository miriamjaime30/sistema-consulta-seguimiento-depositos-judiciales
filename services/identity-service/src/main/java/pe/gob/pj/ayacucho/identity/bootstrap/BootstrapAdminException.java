package pe.gob.pj.ayacucho.identity.bootstrap;

import org.springframework.boot.ExitCodeGenerator;

/**
 * Rechazo controlado del bootstrap del primer administrador. El mensaje nunca contiene la contraseña ni su hash:
 * solo describe la causa con nombres de campo o del archivo de secreto.
 * <p>
 * Implementa {@link ExitCodeGenerator} para que, si el rechazo ocurre durante el arranque del contexto (por ejemplo,
 * {@link Reason#WEB_CONTEXT_NOT_ALLOWED} en el constructor del runner), Spring Boot termine el proceso con el código
 * de la causa y no con el genérico 1.
 */
public class BootstrapAdminException extends RuntimeException implements ExitCodeGenerator {

    /** Causas de rechazo y el código de salida del proceso asociado a cada una. */
    public enum Reason {
        /** Ya existe al menos un usuario activo con el rol ADMINISTRADOR. */
        ADMIN_ALREADY_EXISTS(2),
        /** Datos de entrada, archivo de secreto o forma de entrega de la contraseña no válidos. */
        INVALID_INPUT(3),
        /** El comando se ejecutó dentro de un contexto con servidor web. */
        WEB_CONTEXT_NOT_ALLOWED(4),
        /** El nombre de usuario o el correo ya están registrados. */
        USER_CONFLICT(5),
        /** El catálogo de roles no contiene ADMINISTRADOR (migraciones incompletas). */
        ROLE_CATALOG_MISSING(6);

        private final int exitCode;

        Reason(int exitCode) {
            this.exitCode = exitCode;
        }

        public int exitCode() {
            return exitCode;
        }
    }

    private final Reason reason;

    public BootstrapAdminException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    @Override
    public int getExitCode() {
        return reason.exitCode();
    }
}
