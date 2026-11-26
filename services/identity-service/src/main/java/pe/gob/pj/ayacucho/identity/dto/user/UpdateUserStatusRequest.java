package pe.gob.pj.ayacucho.identity.dto.user;

import jakarta.validation.constraints.NotNull;

/**
 * DTO para la activación o desactivación lógica de una cuenta de usuario (TASK-ID-15, RF-04).
 *
 * @param estado nuevo estado deseado: {@code true} para activo, {@code false} para inactivo
 */
public record UpdateUserStatusRequest(
        @NotNull(message = "El estado es obligatorio")
        Boolean estado
) {
}
