package pe.gob.pj.ayacucho.identity.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import pe.gob.pj.ayacucho.identity.security.RsaKeyProvider;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prepara el despliegue con secretos montados como archivos (Docker/Compose {@code /run/secrets}) usando
 * {@code spring.config.import=configtree:...}, sin modificar la configuración existente:
 * <ul>
 *   <li>un archivo llamado {@code JWT_RSA_PRIVATE_KEY_PEM} resuelve el marcador
 *       {@code ${JWT_RSA_PRIVATE_KEY_PEM:}} de {@code application-prod.yml};</li>
 *   <li>el PEM PKCS#8 multilínea, con salto de línea final, se carga tal cual (no la clave efímera);</li>
 *   <li>el {@code kid} se fija de forma explícita y estable con la variable {@code SECURITY_JWT_RSA_KEYID}.</li>
 * </ul>
 * La clave RSA se genera en memoria solo para la prueba y se escribe en un directorio temporal que JUnit elimina.
 */
@DisplayName("JWT RS256: clave PEM externa por configtree y kid explícito")
class JwtRsaConfigTreeSecretsTest {

    @TempDir
    Path secretsDir;

    private RSAPublicKey expectedPublicKey;

    @BeforeEach
    void writeSecretFile() throws IOException, NoSuchAlgorithmException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        expectedPublicKey = (RSAPublicKey) pair.getPublic();

        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(pair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        Files.writeString(secretsDir.resolve("JWT_RSA_PRIVATE_KEY_PEM"), pem, StandardCharsets.US_ASCII);
    }

    @Test
    @DisplayName("prod + configtree: carga la clave del archivo JWT_RSA_PRIVATE_KEY_PEM (kid por defecto)")
    void loadsExternalPemFromConfigTree() {
        runner(Map.of()).run(context -> {
            assertThat(context).hasNotFailed();
            RsaKeyProvider provider = context.getBean(RsaKeyProvider.class);
            assertThat(provider.getActivePublicKey().getModulus()).isEqualTo(expectedPublicKey.getModulus());
            assertThat(provider.getActiveKeyId()).isEqualTo("identity-2026-v1");
        });
    }

    @Test
    @DisplayName("El kid se fija explícitamente con la variable de entorno SECURITY_JWT_RSA_KEYID")
    void explicitStableKidFromEnvironmentVariable() {
        runner(Map.of("SECURITY_JWT_RSA_KEYID", "scs-demo-2026-01")).run(context -> {
            assertThat(context).hasNotFailed();
            RsaKeyProvider provider = context.getBean(RsaKeyProvider.class);
            assertThat(provider.getActiveKeyId()).isEqualTo("scs-demo-2026-01");
            assertThat(provider.getPublicJwkSet().getKeys()).extracting(k -> k.getKeyID()).contains("scs-demo-2026-01");
            assertThat(provider.getActivePublicKey().getModulus()).isEqualTo(expectedPublicKey.getModulus());
        });
    }

    @Test
    @DisplayName("Sin el archivo de secreto, prod falla al arrancar (sin caer en una clave efímera)")
    void prodFailsWithoutSecretFile() throws IOException {
        Files.delete(secretsDir.resolve("JWT_RSA_PRIVATE_KEY_PEM"));

        runner(Map.of()).run(context -> {
            assertThat(context).hasFailed();
            StringBuilder chain = new StringBuilder();
            for (Throwable t = context.getStartupFailure(); t != null; t = t.getCause()) {
                chain.append(t.getMessage()).append(" | ");
            }
            assertThat(chain.toString()).contains("JWT_RSA_PRIVATE_KEY_PEM");
        });
    }

    private ApplicationContextRunner runner(Map<String, Object> simulatedEnvironmentVariables) {
        return new ApplicationContextRunner()
                .withInitializer(context -> context.getEnvironment().getPropertySources().addAfter(
                        StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME,
                        // El sufijo "-systemEnvironment" activa el mapeo de nombres de variables de entorno de Spring Boot
                        new SystemEnvironmentPropertySource("simulated-" + StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                                simulatedEnvironmentVariables)))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues(
                        "spring.profiles.active=prod",
                        "spring.config.import=configtree:" + secretsDir.toAbsolutePath().toString().replace(File.separatorChar, '/') + "/")
                .withConfiguration(AutoConfigurations.of(
                        ConfigurationPropertiesAutoConfiguration.class, ValidationAutoConfiguration.class))
                .withUserConfiguration(RsaKeyProperties.class, RsaKeyProvider.class);
    }
}
