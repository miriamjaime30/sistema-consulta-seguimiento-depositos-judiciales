package pe.gob.pj.ayacucho.identity.config;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Prueba unitaria para {@link PasswordEncoderConfig}.
 *
 * <p>Verifica los seis criterios de aceptación CA-ID06.1 – CA-ID06.6 definidos
 * en TASK-ID-06 del SDD.
 *
 * <p>Nota de rendimiento: se realizan exactamente dos llamadas a {@code encode()}
 * en {@link #setUpOnce()} para evitar tiempos excesivos con los parámetros OWASP
 * reales (m=65536, t=3). El resto de los criterios reutiliza esos hashes.
 */
@ExtendWith(SpringExtension.class)
@Import(PasswordEncoderConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("PasswordEncoderConfig — criterios CA-ID06.1 a CA-ID06.6")
class PasswordEncoderConfigTest {

    @Autowired
    private PasswordEncoder passwordEncoder;

    /** Hash reutilizado en CA-ID06.2, CA-ID06.3 y CA-ID06.5. */
    private String encodedPassword;

    /** Segundo hash de la misma contraseña, para CA-ID06.4. */
    private String encodedPasswordAgain;

    private static final String RAW_PASSWORD = "TestP@ss_SCS-2024";

    /**
     * Se generan los hashes una sola vez antes de todos los tests.
     * Argon2id con m=65536, t=3 tarda ~100–200 ms por operación;
     * hacerlo aquí evita repetirlo en cada método.
     */
    @BeforeAll
    void setUpOnce() {
        encodedPassword      = passwordEncoder.encode(RAW_PASSWORD);
        encodedPasswordAgain = passwordEncoder.encode(RAW_PASSWORD);
    }

    // -------------------------------------------------------------------------
    // CA-ID06.1  El bean es instancia de Argon2PasswordEncoder
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("CA-ID06.1: el bean PasswordEncoder es instancia de Argon2PasswordEncoder")
    void ca_id06_1_beanEsArgon2PasswordEncoder() {
        assertThat(passwordEncoder)
                .as("El bean debe ser una instancia de Argon2PasswordEncoder (DT-06)")
                .isInstanceOf(Argon2PasswordEncoder.class);
    }

    // -------------------------------------------------------------------------
    // CA-ID06.2  El hash generado lleva la cabecera Argon2id con parámetros OWASP
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("CA-ID06.2: el hash comienza con la cabecera Argon2id OWASP ($argon2id$v=19$m=65536,t=3,p=1$)")
    void ca_id06_2_hashTieneCabeceraArgon2id() {
        assertThat(encodedPassword)
                .as("El hash debe iniciar con la cabecera Argon2id con parámetros OWASP")
                .startsWith("$argon2id$v=19$m=65536,t=3,p=1$");
    }

    // -------------------------------------------------------------------------
    // CA-ID06.3  El hash es suficientemente corto para almacenarse en BD
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("CA-ID06.3: la longitud del hash es menor de 255 caracteres")
    void ca_id06_3_longitudHashMenorDe255() {
        assertThat(encodedPassword.length())
                .as("El hash Argon2id no debe superar 254 caracteres")
                .isLessThan(255);
    }

    // -------------------------------------------------------------------------
    // CA-ID06.4  Dos llamadas con la misma contraseña producen hashes distintos
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("CA-ID06.4: dos codificaciones de la misma contraseña producen hashes distintos (salt aleatorio)")
    void ca_id06_4_salsaAleatoria() {
        assertThat(encodedPassword)
                .as("Argon2id debe usar un salt aleatorio: los hashes deben diferir")
                .isNotEqualTo(encodedPasswordAgain);
    }

    // -------------------------------------------------------------------------
    // CA-ID06.5  matches() verifica correctamente
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("CA-ID06.5: matches() retorna true para contraseña correcta y false para contraseña incorrecta")
    void ca_id06_5_matchesCorrecto() {
        assertThat(passwordEncoder.matches(RAW_PASSWORD, encodedPassword))
                .as("matches() debe retornar true para la contraseña correcta")
                .isTrue();

        assertThat(passwordEncoder.matches("ContraseñaIncorrecta!", encodedPassword))
                .as("matches() debe retornar false para una contraseña incorrecta")
                .isFalse();
    }

    // -------------------------------------------------------------------------
    // CA-ID06.6  Comportamiento con entrada nula y hash malformado
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("CA-ID06.6a: encode(null) lanza una excepción de tipo RuntimeException")
    void ca_id06_6a_encodeNullLanzaExcepcion() {
        // Spring Security Argon2PasswordEncoder lanza NullPointerException (que extiende RuntimeException)
        // cuando rawPassword es null, en lugar de IllegalArgumentException.
        // Ambas son excepciones no comprobadas aceptables para este contrato.
        assertThatThrownBy(() -> passwordEncoder.encode(null))
                .as("encode(null) debe lanzar una excepción no comprobada (RuntimeException o subclase)")
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("CA-ID06.6b: matches() con hash malformado no retorna true")
    void ca_id06_6b_hashMalformadoNoRetornaTrue() {
        String hashMalformado = "not-a-valid-argon2id-hash";
        boolean resultado = false;
        try {
            resultado = passwordEncoder.matches(RAW_PASSWORD, hashMalformado);
        } catch (Exception ignored) {
            // Una excepción también es un comportamiento aceptable;
            // lo importante es que no retorne true silenciosamente.
        }
        assertThat(resultado)
                .as("matches() con hash malformado no debe retornar true")
                .isFalse();
    }
}
