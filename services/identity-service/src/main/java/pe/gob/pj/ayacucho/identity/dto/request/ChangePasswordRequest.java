package pe.gob.pj.ayacucho.identity.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * DTO para el cambio voluntario de contraseña por el usuario autenticado (RF-04).
 */
public record ChangePasswordRequest(
        @NotBlank(message = "La contraseña actual es obligatoria")
        @Size(min = 1, max = 128, message = "La contraseña actual excede el límite permitido")
        String currentPassword,

        @NotBlank(message = "La nueva contraseña es obligatoria")
        @Size(min = 8, max = 128, message = "La nueva contraseña debe tener entre 8 y 128 caracteres")
        String newPassword
) {
}
