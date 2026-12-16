package pe.gob.pj.ayacucho.identity.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Comando de un solo uso que crea el primer administrador y termina el proceso.
 * <p>
 * Se activa únicamente con el perfil {@code bootstrap-admin}, cuyo archivo {@code application-bootstrap-admin.yml}
 * fija {@code spring.main.web-application-type=none}: no se arranca servidor web ni se publica ningún endpoint.
 * Como defensa adicional, el constructor rechaza un contexto con servidor web; al ser un singleton, el fallo ocurre
 * durante el refresco del contexto, antes de que el servidor empiece a aceptar conexiones.
 * <p>
 * La contraseña solo se lee del archivo indicado en {@code app.bootstrap-admin.password-file}; si se intenta
 * entregar como propiedad ({@code app.bootstrap-admin.password}, por variable de entorno o argumento) se rechaza.
 * Códigos de salida: 0 creado; ver {@link BootstrapAdminException.Reason} para los rechazos; 1 error inesperado.
 */
@Component
@Profile(BootstrapAdminService.PROFILE)
@EnableConfigurationProperties(BootstrapAdminProperties.class)
public class BootstrapAdminRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BootstrapAdminRunner.class);

    static final List<String> FORBIDDEN_INLINE_PASSWORD_PROPERTIES = List.of(
            "app.bootstrap-admin.password",
            "app.bootstrap-admin.contrasena"
    );

    private final BootstrapAdminService service;
    private final BootstrapAdminProperties properties;
    private final BootstrapAdminPasswordFileReader passwordFileReader;
    private final Environment environment;
    private final ApplicationContext context;
    private final boolean exitOnCompletion;

    private volatile Integer exitCode;

    @Autowired
    public BootstrapAdminRunner(
            BootstrapAdminService service,
            BootstrapAdminProperties properties,
            Environment environment,
            ApplicationContext context,
            @Value("${app.bootstrap-admin.exit-on-completion:true}") boolean exitOnCompletion) {
        this(service, properties, new BootstrapAdminPasswordFileReader(), environment, context, exitOnCompletion);
    }

    BootstrapAdminRunner(
            BootstrapAdminService service,
            BootstrapAdminProperties properties,
            BootstrapAdminPasswordFileReader passwordFileReader,
            Environment environment,
            ApplicationContext context,
            boolean exitOnCompletion) {
        if (context instanceof WebServerApplicationContext) {
            throw new BootstrapAdminException(BootstrapAdminException.Reason.WEB_CONTEXT_NOT_ALLOWED,
                    "El bootstrap del administrador no puede ejecutarse con servidor web; use spring.main.web-application-type=none.");
        }
        this.service = service;
        this.properties = properties;
        this.passwordFileReader = passwordFileReader;
        this.environment = environment;
        this.context = context;
        this.exitOnCompletion = exitOnCompletion;
    }

    @Override
    public void run(ApplicationArguments args) {
        int code = execute();
        this.exitCode = code;
        if (exitOnCompletion) {
            System.exit(SpringApplication.exit(context, () -> code));
        }
    }

    /** Ejecuta el bootstrap y devuelve el código de salida; nunca registra la contraseña ni su hash. */
    int execute() {
        try {
            rejectInlinePassword();
            String password = passwordFileReader.read(properties.passwordFile());
            BootstrapAdminService.Result result = service.createFirstAdministrator(
                    properties.nombres(), properties.apellidos(), properties.username(), properties.correo(), password);
            log.info("Bootstrap completado: administrador '{}' creado (id {}). Auditoría registrada con identidad {}.",
                    result.username(), result.idUsuario(), BootstrapAdminService.OPERATION_IDENTITY);
            return 0;
        } catch (BootstrapAdminException e) {
            log.error("Bootstrap rechazado [{}]: {}", e.reason(), e.getMessage());
            return e.reason().exitCode();
        } catch (RuntimeException e) {
            // Solo el tipo de excepción: los mensajes de drivers o de persistencia no se registran.
            log.error("Bootstrap fallido por error inesperado ({}); no se creó ningún usuario.", e.getClass().getName());
            return 1;
        }
    }

    Integer exitCode() {
        return exitCode;
    }

    private void rejectInlinePassword() {
        for (String property : FORBIDDEN_INLINE_PASSWORD_PROPERTIES) {
            if (environment.containsProperty(property)) {
                throw new BootstrapAdminException(BootstrapAdminException.Reason.INVALID_INPUT,
                        "No se admite la contraseña como propiedad, variable de entorno ni argumento (" + property
                                + "); use app.bootstrap-admin.password-file con un archivo de secreto.");
            }
        }
    }
}
