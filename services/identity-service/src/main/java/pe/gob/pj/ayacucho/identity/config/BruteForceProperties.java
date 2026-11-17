package pe.gob.pj.ayacucho.identity.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.Setter;

/**
 * Propiedades de configuración para la protección contra fuerza bruta.
 * <p>
 * Vinculadas al prefijo {@code security.auth.brute-force} en {@code application.yml}.
 * Los contadores se gestionan en Redis (OBS-04).
 *
 * @see <a href="../../.kiro/specs/identity-service/design.md">Design §3.4</a>
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "security.auth.brute-force")
public class BruteForceProperties {

    /** Número máximo de intentos fallidos antes del bloqueo. */
    @Min(1)
    @Max(100)
    private int maxAttempts = 5;

    /** Duración del bloqueo temporal en minutos. */
    @Min(1)
    private int lockDurationMinutes = 30;

    /** Ventana de tiempo para contar intentos en minutos. */
    @Min(1)
    private int windowMinutes = 15;

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public int getLockDurationMinutes() {
        return lockDurationMinutes;
    }

    public void setLockDurationMinutes(int lockDurationMinutes) {
        this.lockDurationMinutes = lockDurationMinutes;
    }

    public int getWindowMinutes() {
        return windowMinutes;
    }

    public void setWindowMinutes(int windowMinutes) {
        this.windowMinutes = windowMinutes;
    }
}
