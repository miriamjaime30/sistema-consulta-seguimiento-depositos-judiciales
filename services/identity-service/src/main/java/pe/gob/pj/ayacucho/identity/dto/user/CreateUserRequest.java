package pe.gob.pj.ayacucho.identity.dto.user;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Set;

/**
 * DTO para la solicitud de creación de usuario interno (TASK-ID-15, RF-04, DT-04, DT-06).
 *
 * @param nombres   nombres del usuario, obligatorio (máx 100)
 * @param apellidos apellidos del usuario, obligatorio (máx 100)
 * @param username  nombre de usuario único, sin '@' (mín 3, máx 50)
 * @param correo    correo electrónico único y obligatorio (máx 150)
 * @param password  contraseña en texto plano para hash Argon2id (mín 8, máx 128)
 * @param roles     conjunto opcional de nombres de roles a asignar
 */
public record CreateUserRequest(
        @NotBlank(message = "Los nombres son obligatorios")
        @Size(max = 100, message = "Los nombres no pueden exceder 100 caracteres")
        String nombres,

        @NotBlank(message = "Los apellidos son obligatorios")
        @Size(max = 100, message = "Los apellidos no pueden exceder 100 caracteres")
        String apellidos,

        @NotBlank(message = "El nombre de usuario es obligatorio")
        @Size(min = 3, max = 50, message = "El nombre de usuario debe tener entre 3 y 50 caracteres")
        @Pattern(regexp = "^[a-zA-Z0-9._-]+$", message = "El nombre de usuario solo puede contener letras, números, puntos, guiones y guiones bajos (sin '@')")
        String username,

        @NotBlank(message = "El correo electrónico es obligatorio")
        @Email(message = "El formato del correo electrónico es inválido")
        @Size(max = 150, message = "El correo electrónico no puede exceder 150 caracteres")
        String correo,

        @NotBlank(message = "La contraseña es obligatoria")
        @Size(min = 8, max = 128, message = "La contraseña debe tener entre 8 y 128 caracteres")
        String password,

        Set<String> roles
) {
}
