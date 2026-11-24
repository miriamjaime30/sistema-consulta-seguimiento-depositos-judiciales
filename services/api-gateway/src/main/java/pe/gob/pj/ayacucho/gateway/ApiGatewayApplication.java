package pe.gob.pj.ayacucho.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Punto de entrada del API Gateway para el Sistema de Consulta y Seguimiento
 * de Depósitos Judiciales — Corte Superior de Justicia de Ayacucho.
 *
 * Basado en Spring Cloud Gateway reactivo sobre WebFlux / Netty.
 */
@SpringBootApplication
public class ApiGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(ApiGatewayApplication.class, args);
    }
}
