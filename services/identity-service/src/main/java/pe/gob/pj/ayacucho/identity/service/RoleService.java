package pe.gob.pj.ayacucho.identity.service;

import pe.gob.pj.ayacucho.identity.dto.role.PermissionResponse;
import pe.gob.pj.ayacucho.identity.dto.role.RoleResponse;

import java.util.List;

/**
 * Servicio para consulta de catálogos de roles y permisos RBAC (TASK-ID-15, TASK-ID-17, RF-05).
 */
public interface RoleService {

    List<RoleResponse> getAllRoles();

    List<PermissionResponse> getAllPermissions();
}
