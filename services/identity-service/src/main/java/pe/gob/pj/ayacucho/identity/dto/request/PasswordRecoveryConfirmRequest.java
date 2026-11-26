package pe.gob.pj.ayacucho.identity.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * DTO de confirmación de restablecimiento de contraseña mediante token de un solo uso (RF-04).
 */
public record PasswordRecoveryConfirmRequest(
        @NotBlank(message = "El token de recuperación es obligatorio")
        @Size(min = 16, max = 128, message = "El formato del token de recuperación es inválido")
        String token,

        @NotBlank(message = "La nueva contraseña es obligatoria")
        @Size(min = 8, max = 128, message = "La nueva contraseña debe tener entre 8 y 128 caracteres")
        String newPassword
) {
}
