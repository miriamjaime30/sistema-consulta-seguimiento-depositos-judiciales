package pe.gob.pj.ayacucho.identity.bootstrap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Comprueba con un entorno de Spring real (no MockEnvironment) los nombres de variables de entorno documentados en
 * {@code application-bootstrap-admin.yml} y que la contraseña entregada por variable de entorno se detecta y rechaza.
 */
@DisplayName("Bootstrap admin: nombres de variables de entorno")
class BootstrapAdminEnvironmentBindingTest {

    @Test
    @DisplayName("APP_BOOTSTRAPADMIN_* enlaza las propiedades app.bootstrap-admin.*")
    void canonicalEnvironmentVariablesBind() {
        StandardEnvironment env = environment(Map.of(
                "APP_BOOTSTRAPADMIN_USERNAME", "admin.demo",
                "APP_BOOTSTRAPADMIN_CORREO", "admin.demo@ejemplo.invalid",
                "APP_BOOTSTRAPADMIN_NOMBRES", "Ana",
                "APP_BOOTSTRAPADMIN_APELLIDOS", "Pérez",
                "APP_BOOTSTRAPADMIN_PASSWORDFILE", "/run/secrets/bootstrap_admin_password"));

        BootstrapAdminProperties props = Binder.get(env)
                .bind("app.bootstrap-admin", BootstrapAdminProperties.class).get();

        assertThat(props).isEqualTo(new BootstrapAdminProperties("admin.demo", "admin.demo@ejemplo.invalid",
                "Ana", "Pérez", "/run/secrets/bootstrap_admin_password"));
    }

    @Test
    @DisplayName("La contraseña por variable de entorno se rechaza con cualquiera de las dos formas de nombre")
    void passwordEnvironmentVariableIsRejected() {
        for (String name : new String[]{"APP_BOOTSTRAPADMIN_PASSWORD", "APP_BOOTSTRAP_ADMIN_PASSWORD"}) {
            BootstrapAdminService service = mock(BootstrapAdminService.class);
            StandardEnvironment env = environment(Map.of(name, "valor-que-no-debe-usarse"));
            BootstrapAdminRunner runner = new BootstrapAdminRunner(service,
                    new BootstrapAdminProperties("admin.demo", "admin.demo@ejemplo.invalid", "Ana", "Pérez", "/no/importa"),
                    new BootstrapAdminPasswordFileReader(), env, new GenericApplicationContext(), false);

            assertThat(runner.execute()).as(name).isEqualTo(BootstrapAdminException.Reason.INVALID_INPUT.exitCode());
            verifyNoInteractions(service);
        }
    }

    @Test
    @DisplayName("El perfil bootstrap-admin desactiva Flyway y el servidor web y usa inicialización perezosa")
    void profileDisablesFlywayAndWeb() throws java.io.IOException {
        var sources = new org.springframework.boot.env.YamlPropertySourceLoader().load("bootstrap-admin",
                new org.springframework.core.io.ClassPathResource("application-bootstrap-admin.yml"));
        assertThat(sources).hasSize(1);
        assertThat(String.valueOf(sources.get(0).getProperty("spring.flyway.enabled"))).isEqualTo("false");
        assertThat(String.valueOf(sources.get(0).getProperty("spring.main.web-application-type"))).isEqualTo("none");
        assertThat(String.valueOf(sources.get(0).getProperty("spring.main.lazy-initialization"))).isEqualTo("true");
    }

    private static StandardEnvironment environment(Map<String, Object> variables) {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new SystemEnvironmentPropertySource(
                "simulated-" + StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
        ConfigurationPropertySources.attach(env);
        return env;
    }
}
