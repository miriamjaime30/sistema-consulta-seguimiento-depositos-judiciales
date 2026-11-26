package pe.gob.pj.ayacucho.identity.dto.user;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * DTO de respuesta para operaciones sobre usuarios internos (TASK-ID-15, RF-04, RNF-SEC-06).
 * Por diseño estricto de seguridad, jamás incluye contraseñas, hashes ni secretos.
 *
 * @param idUsuario     identificador único UUID
 * @param nombres       nombres del usuario
 * @param apellidos     apellidos del usuario
 * @param username      nombre de usuario canónico
 * @param correo        correo electrónico
 * @param estado        estado activo (true) o inactivo/baja lógica (false)
 * @param roles         nombres de roles asignados
 * @param creadoEn      fecha y hora de creación
 * @param actualizadoEn fecha y hora de última actualización
 */
public record UserResponse(
        UUID idUsuario,
        String nombres,
        String apellidos,
        String username,
        String correo,
        boolean estado,
        Set<String> roles,
        Instant creadoEn,
        Instant actualizadoEn
) {
}
