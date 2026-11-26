package pe.gob.pj.ayacucho.identity.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Propiedades de configuración para recuperación de contraseña y control anti-abuso (RF-04).
 * Vinculadas al prefijo {@code security.auth.recovery}.
 */
@Validated
@ConfigurationProperties(prefix = "security.auth.recovery")
public class PasswordRecoveryProperties {

    @Min(1)
    @Max(60)
    private int tokenExpirationMinutes = 15;

    @Min(1)
    private int windowMinutes = 15;

    @Min(1)
    private int requestMaxPerIp = 5;

    @Min(1)
    private int requestMaxPerEmail = 3;

    @Min(1)
    private int confirmMaxPerIp = 10;

    public int getTokenExpirationMinutes() {
        return tokenExpirationMinutes;
    }

    public void setTokenExpirationMinutes(int tokenExpirationMinutes) {
        this.tokenExpirationMinutes = tokenExpirationMinutes;
    }

    public int getWindowMinutes() {
        return windowMinutes;
    }

    public void setWindowMinutes(int windowMinutes) {
        this.windowMinutes = windowMinutes;
    }

    public int getRequestMaxPerIp() {
        return requestMaxPerIp;
    }

    public void setRequestMaxPerIp(int requestMaxPerIp) {
        this.requestMaxPerIp = requestMaxPerIp;
    }

    public int getRequestMaxPerEmail() {
        return requestMaxPerEmail;
    }

    public void setRequestMaxPerEmail(int requestMaxPerEmail) {
        this.requestMaxPerEmail = requestMaxPerEmail;
    }

    public int getConfirmMaxPerIp() {
        return confirmMaxPerIp;
    }

    public void setConfirmMaxPerIp(int confirmMaxPerIp) {
        this.confirmMaxPerIp = confirmMaxPerIp;
    }
}
