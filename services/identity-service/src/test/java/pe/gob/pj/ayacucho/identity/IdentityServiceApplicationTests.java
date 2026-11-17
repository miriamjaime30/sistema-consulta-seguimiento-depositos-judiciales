package pe.gob.pj.ayacucho.identity;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Prueba de humo: verifica que el contexto de Spring Boot se carga
 * correctamente con la configuración de test.
 */
@SpringBootTest
@ActiveProfiles("test")
class IdentityServiceApplicationTests {

    @Test
    void contextLoads() {
        // Verifica que el contexto de la aplicación arranca sin errores.
    }
}
