package pe.gob.pj.ayacucho.identity.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.gob.pj.ayacucho.identity.dto.role.PermissionResponse;
import pe.gob.pj.ayacucho.identity.dto.role.RoleResponse;
import pe.gob.pj.ayacucho.identity.service.RoleService;

import java.util.List;
import java.util.Objects;

/**
 * Controlador REST para la consulta de catálogos de roles y permisos institucionales (TASK-ID-15, TASK-ID-17, RF-05).
 */
@RestController
@RequestMapping("/api/v1")
public class RoleController {

    private final RoleService roleService;

    public RoleController(RoleService roleService) {
        this.roleService = Objects.requireNonNull(roleService, "roleService no puede ser nulo");
    }

    @GetMapping("/roles")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<List<RoleResponse>> getAllRoles() {
        List<RoleResponse> roles = roleService.getAllRoles();
        return ResponseEntity.ok(roles);
    }

    @GetMapping("/permissions")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<List<PermissionResponse>> getAllPermissions() {
        List<PermissionResponse> permissions = roleService.getAllPermissions();
        return ResponseEntity.ok(permissions);
    }
}
