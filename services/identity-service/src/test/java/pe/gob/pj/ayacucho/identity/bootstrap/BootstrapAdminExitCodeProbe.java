package pe.gob.pj.ayacucho.identity.bootstrap;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Proceso auxiliar de {@link BootstrapAdminExitCodeProcessTest}: se ejecuta en una JVM propia para observar el código
 * de salida real del proceso. Escenarios (primer argumento):
 * <ul>
 *   <li>{@code web}: el runner dentro de un contexto con servidor web (Tomcat) → debe terminar con 4;</li>
 *   <li>{@code ok} / {@code admin-exists}: contexto sin web y {@code exit-on-completion=true}, con el servicio
 *       sustituido → {@code System.exit} debe propagar 0 / 2.</li>
 * </ul>
 * El segundo argumento es la ruta del archivo de contraseña (escenarios sin web).
 */
public final class BootstrapAdminExitCodeProbe {

    private BootstrapAdminExitCodeProbe() {
    }

    public static void main(String[] args) {
        String scenario = args[0];
        boolean web = "web".equals(scenario);
        SpringApplication app = new SpringApplication(web ? WebProbe.class : NoneProbe.class);
        app.setWebApplicationType(web ? WebApplicationType.SERVLET : WebApplicationType.NONE);
        app.setDefaultProperties(Map.of(
                "server.port", "0",
                "spring.main.banner-mode", "off",
                "probe.scenario", scenario,
                "probe.password-file", args.length > 1 ? args[1] : ""));
        app.run();
    }

    // Sin @Configuration a propósito: se registran como fuentes explícitas (modo lite) y así el escaneo de
    // componentes de IdentityServiceApplication no las recoge en otras pruebas del mismo paquete.
    @ImportAutoConfiguration(ServletWebServerFactoryAutoConfiguration.class)
    static class WebProbe {
        @Bean
        BootstrapAdminRunner bootstrapAdminRunner(ApplicationContext context, Environment environment) {
            // El constructor rechaza el contexto web antes de usar cualquier dependencia.
            return new BootstrapAdminRunner(null, null, new BootstrapAdminPasswordFileReader(), environment, context, true);
        }
    }

    static class NoneProbe {
        @Bean
        BootstrapAdminRunner bootstrapAdminRunner(ApplicationContext context, Environment environment) {
            BootstrapAdminService service = mock(BootstrapAdminService.class);
            if ("admin-exists".equals(environment.getProperty("probe.scenario"))) {
                when(service.createFirstAdministrator(any(), any(), any(), any(), any())).thenThrow(
                        new BootstrapAdminException(BootstrapAdminException.Reason.ADMIN_ALREADY_EXISTS, "ya existe"));
            } else {
                when(service.createFirstAdministrator(any(), any(), any(), any(), any()))
                        .thenReturn(new BootstrapAdminService.Result(UUID.randomUUID(), "admin.demo"));
            }
            BootstrapAdminProperties properties = new BootstrapAdminProperties("admin.demo",
                    "admin.demo@ejemplo.invalid", "Ana", "Pérez", environment.getProperty("probe.password-file"));
            return new BootstrapAdminRunner(service, properties, new BootstrapAdminPasswordFileReader(), environment,
                    context, true);
        }
    }
}
