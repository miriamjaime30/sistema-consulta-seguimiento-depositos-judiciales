package pe.gob.pj.ayacucho.judicial;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class JudicialServiceApplicationTests {

    @Test
    @DisplayName("El contexto de Spring Boot de Judicial Service debe inicializarse correctamente")
    void contextLoads() {
    }
}
