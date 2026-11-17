package pe.gob.pj.ayacucho.identity;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Punto de entrada del microservicio Identity Service.
 * <p>
 * Responsable de la gestión de identidad, autenticación JWT RS256,
 * control de acceso basado en roles y permisos (RBAC), y auditoría
 * de eventos de seguridad.
 */
@SpringBootApplication
public class IdentityServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(IdentityServiceApplication.class, args);
    }
}
