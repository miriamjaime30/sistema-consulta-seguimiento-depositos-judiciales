package pe.gob.pj.ayacucho.identity.bootstrap;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Datos no sensibles del primer administrador y ruta del archivo de secreto con su contraseña.
 * <p>
 * La contraseña no se acepta como propiedad, variable de entorno ni argumento: solo se lee de
 * {@code passwordFile} (por ejemplo, un secreto de Docker Compose montado en {@code /run/secrets}).
 * No existen valores por defecto para la identidad del administrador.
 */
@ConfigurationProperties(prefix = "app.bootstrap-admin")
public record BootstrapAdminProperties(
        String username,
        String correo,
        String nombres,
        String apellidos,
        String passwordFile
) {
}
