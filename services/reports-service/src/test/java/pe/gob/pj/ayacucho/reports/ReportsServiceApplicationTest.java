package pe.gob.pj.ayacucho.reports;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * Prueba de carga de contexto para Reports Service en modo autónomo.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ReportsServiceApplicationTest {

    @Test
    @DisplayName("El contexto de Spring Boot debe cargar exitosamente en modo aislado")
    void contextLoads() {
        assertDoesNotThrow(() -> {
            // El contexto se inicializa correctamente con el consumidor AMQP desactivado
        });
    }
}
