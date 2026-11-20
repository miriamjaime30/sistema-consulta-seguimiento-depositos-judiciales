package pe.gob.pj.ayacucho.reports;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Punto de entrada principal para Reports Service — Corte Superior de Justicia de Ayacucho.
 *
 * <p>Responsable del procesamiento de proyecciones analíticas, agregaciones judiciales,
 * reportes operacionales y auditoría de estado consolidado (Event-Carried State Transfer).
 *
 * <p><b>Fase TASK-JUD-06-E-01:</b> Andamiaje inicial delimitado sin persistencia PostgreSQL
 * ni consumidor activo de RabbitMQ. Operación 100% aislada.
 */
@SpringBootApplication
public class ReportsServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(ReportsServiceApplication.class, args);
    }
}
