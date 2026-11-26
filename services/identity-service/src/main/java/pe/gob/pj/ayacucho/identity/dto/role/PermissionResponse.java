package pe.gob.pj.ayacucho.identity.dto.role;

/**
 * DTO de respuesta para catálogo de permisos granulares (TASK-ID-15, RF-05).
 *
 * @param idPermiso     identificador numérico del permiso
 * @param codigoPermiso código funcional único (ej. USUARIO_CREAR)
 * @param descripcion   descripción del permiso
 * @param modulo        módulo funcional (ej. IDENTIDAD, JUDICIAL)
 */
public record PermissionResponse(
        Integer idPermiso,
        String codigoPermiso,
        String descripcion,
        String modulo
) {
}
