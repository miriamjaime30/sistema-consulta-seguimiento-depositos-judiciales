package pe.gob.pj.ayacucho.identity.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

/**
 * Propiedades de configuración para la gestión de claves asimétricas RSA (DT-07, OBS-05).
 *
 * <p>Vinculadas al prefijo {@code security.jwt.rsa} en {@code application.yml}.
 *
 * <p>Reglas de seguridad:
 * <ul>
 *   <li>La clave privada RSA real se inyecta exclusivamente vía variable de entorno en producción.</li>
 *   <li>Nunca se escriben claves privadas en archivos versionables, JAR ni Git.</li>
 *   <li>No se utiliza Lombok en este componente.</li>
 * </ul>
 *
 * @see <a href="../../.kiro/specs/identity-service/design.md">Design §3.2</a>
 */
@Component
@Validated
@ConfigurationProperties(prefix = "security.jwt.rsa")
public class RsaKeyProperties {

    /** Identificador de la clave activa en el encabezado JOSE (kid). */
    @NotBlank
    private String keyId = "identity-2026-v1";

    /** Período de gracia en minutos para conservar claves anteriores en el JWKSet tras rotación. */
    @Min(1)
    private long gracePeriodMinutes = 20;

    /** Clave privada RSA en formato PKCS#8 PEM. Inyectada vía JWT_RSA_PRIVATE_KEY_PEM en prod. */
    private String privateKeyPem = "";

    public RsaKeyProperties() {
    }

    public String getKeyId() {
        return keyId;
    }

    public void setKeyId(String keyId) {
        this.keyId = keyId;
    }

    public long getGracePeriodMinutes() {
        return gracePeriodMinutes;
    }

    public void setGracePeriodMinutes(long gracePeriodMinutes) {
        this.gracePeriodMinutes = gracePeriodMinutes;
    }

    public String getPrivateKeyPem() {
        return privateKeyPem;
    }

    public void setPrivateKeyPem(String privateKeyPem) {
        this.privateKeyPem = privateKeyPem;
    }
}
