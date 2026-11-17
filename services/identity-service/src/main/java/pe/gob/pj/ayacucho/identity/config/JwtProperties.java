package pe.gob.pj.ayacucho.identity.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

/**
 * Propiedades de configuración para los tokens JWT.
 * <p>
 * Vinculadas al prefijo {@code security.jwt} en {@code application.yml}.
 * <ul>
 *   <li>Access Token: 900 s (15 minutos estrictos, DT-07)</li>
 *   <li>Refresh Token: 7 días predeterminado configurable (OBS-01)</li>
 * </ul>
 *
 * @see <a href="../../.kiro/specs/identity-service/design.md">Design §3.3</a>
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "security.jwt")
public class JwtProperties {

    /** Expiración del Access Token en segundos. Estrictamente 900 s (DT-07). */
    @Min(60)
    private int accessTokenExpirationSeconds = 900;

    /** Expiración del Refresh Token en días. Predeterminado 7 (OBS-01). */
    @Min(1)
    private int refreshTokenExpirationDays = 7;

    /** Emisor (issuer) incluido en los claims del JWT. */
    @NotBlank
    private String issuer = "https://pj.ayacucho.gob.pe/identity";

    public int getAccessTokenExpirationSeconds() {
        return accessTokenExpirationSeconds;
    }

    public void setAccessTokenExpirationSeconds(int accessTokenExpirationSeconds) {
        this.accessTokenExpirationSeconds = accessTokenExpirationSeconds;
    }

    public int getRefreshTokenExpirationDays() {
        return refreshTokenExpirationDays;
    }

    public void setRefreshTokenExpirationDays(int refreshTokenExpirationDays) {
        this.refreshTokenExpirationDays = refreshTokenExpirationDays;
    }

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }
}
