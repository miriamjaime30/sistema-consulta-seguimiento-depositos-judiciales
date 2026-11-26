package pe.gob.pj.ayacucho.identity.dto.user;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * DTO para la modificación de datos de un usuario interno (TASK-ID-15, RF-04, DT-04).
 * Permite modificar nombres, apellidos y correo electrónico.
 * No modifica contraseña ni nombre de usuario (username canónico inmutable).
 *
 * @param nombres   nombres del usuario (máx 100)
 * @param apellidos apellidos del usuario (máx 100)
 * @param correo    correo electrónico único (máx 150)
 */
public record UpdateUserRequest(
        @NotBlank(message = "Los nombres son obligatorios")
        @Size(max = 100, message = "Los nombres no pueden exceder 100 caracteres")
        String nombres,

        @NotBlank(message = "Los apellidos son obligatorios")
        @Size(max = 100, message = "Los apellidos no pueden exceder 100 caracteres")
        String apellidos,

        @NotBlank(message = "El correo electrónico es obligatorio")
        @Email(message = "El formato del correo electrónico es inválido")
        @Size(max = 150, message = "El correo electrónico no puede exceder 150 caracteres")
        String correo
) {
}
