package pe.gob.pj.ayacucho.identity.dto.user;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.util.Set;

/**
 * DTO para la asignación o actualización de roles de un usuario (TASK-ID-15, RF-05).
 *
 * @param roles conjunto de nombres de roles a asignar (no puede ser vacío)
 */
public record AssignRolesRequest(
        @NotEmpty(message = "Debe especificar al menos un rol")
        Set<@NotBlank(message = "El nombre del rol no puede estar en blanco") String> roles
) {
}
