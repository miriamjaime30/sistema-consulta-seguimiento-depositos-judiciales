package pe.gob.pj.ayacucho.identity.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Configuración del PasswordEncoder para el Identity Service.
 *
 * <p>Utiliza exclusivamente Argon2id con parámetros OWASP mínimos (DT-06, RNF-SEC-01).
 * Queda expresamente prohibido el uso de bcrypt, SHA-256,
 * {@code DelegatingPasswordEncoder} o cualquier otro mecanismo alternativo.
 *
 * <p>Parámetros OWASP (configuración mínima recomendada):
 * <ul>
 *   <li>Salt: 16 bytes</li>
 *   <li>Hash: 32 bytes</li>
 *   <li>Paralelismo: 1 hilo</li>
 *   <li>Memoria: 65 536 KB (64 MiB)</li>
 *   <li>Iteraciones: 3</li>
 * </ul>
 */
@Configuration
public class PasswordEncoderConfig {

    /**
     * Bean {@link PasswordEncoder} configurado con Argon2id exclusivamente (DT-06).
     *
     * @return instancia de {@link Argon2PasswordEncoder} con parámetros OWASP.
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        // saltLength=16, hashLength=32, parallelism=1, memory=65536, iterations=3
        return new Argon2PasswordEncoder(16, 32, 1, 65536, 3);
    }
}
