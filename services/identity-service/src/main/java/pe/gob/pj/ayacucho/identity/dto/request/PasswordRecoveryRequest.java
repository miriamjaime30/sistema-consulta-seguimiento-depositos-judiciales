package pe.gob.pj.ayacucho.identity.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * DTO de solicitud pública de recuperación de contraseña (RF-04).
 */
public record PasswordRecoveryRequest(
        @NotBlank(message = "El correo electrónico es obligatorio")
        @Email(message = "El formato del correo electrónico es inválido")
        @Size(max = 150, message = "El correo electrónico no puede exceder 150 caracteres")
        String correo
) {
}
