package pe.gob.pj.ayacucho.judicial;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Punto de entrada del microservicio Judicial Service.
 * <p>
 * Responsable de la gestión de beneficiarios, expedientes judiciales,
 * depósitos judiciales, versiones inmutables, solicitudes de cambio,
 * historial de transiciones y auditoría legal — Corte Superior de Justicia de Ayacucho.
 */
@SpringBootApplication
public class JudicialServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(JudicialServiceApplication.class, args);
    }
}
