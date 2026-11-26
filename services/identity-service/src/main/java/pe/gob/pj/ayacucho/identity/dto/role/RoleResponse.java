package pe.gob.pj.ayacucho.identity.dto.role;

import java.util.Set;

/**
 * DTO de respuesta para catálogo de roles y sus permisos (TASK-ID-15, RF-05).
 *
 * @param idRol       identificador numérico del rol
 * @param nombreRol   nombre canónico del rol (ej. ADMINISTRADOR)
 * @param descripcion descripción funcional
 * @param permisos    códigos de los permisos asociados al rol
 */
public record RoleResponse(
        Integer idRol,
        String nombreRol,
        String descripcion,
        Set<String> permisos
) {
}
