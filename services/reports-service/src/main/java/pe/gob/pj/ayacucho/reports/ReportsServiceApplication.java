package pe.gob.pj.ayacucho.reports;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Punto de entrada principal para Reports Service — Corte Superior de Justicia de Ayacucho.
 *
 * <p>Responsable del procesamiento de proyecciones analíticas, agregaciones judiciales,
 * reportes operacionales y auditoría de estado consolidado (Event-Carried State Transfer).
 *
 * <p><b>Fase TASK-JUD-06-E-03:</b> Consumidor AMQP, Sweeper Durable y Publicador DLQ Outbox.
 */
@SpringBootApplication
@EnableScheduling
public class ReportsServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(ReportsServiceApplication.class, args);
    }
}
