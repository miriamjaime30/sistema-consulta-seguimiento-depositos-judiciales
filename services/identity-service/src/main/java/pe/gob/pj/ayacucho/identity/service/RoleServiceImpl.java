package pe.gob.pj.ayacucho.identity.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.identity.domain.Permiso;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.dto.role.PermissionResponse;
import pe.gob.pj.ayacucho.identity.dto.role.RoleResponse;
import pe.gob.pj.ayacucho.identity.repository.PermisoRepository;
import pe.gob.pj.ayacucho.identity.repository.RolRepository;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Implementación de {@link RoleService} para la consulta de roles y permisos.
 */
@Service
@Transactional(readOnly = true)
public class RoleServiceImpl implements RoleService {

    private final RolRepository rolRepository;
    private final PermisoRepository permisoRepository;

    public RoleServiceImpl(RolRepository rolRepository, PermisoRepository permisoRepository) {
        this.rolRepository = Objects.requireNonNull(rolRepository, "rolRepository no puede ser nulo");
        this.permisoRepository = Objects.requireNonNull(permisoRepository, "permisoRepository no puede ser nulo");
    }

    @Override
    public List<RoleResponse> getAllRoles() {
        return rolRepository.findAll().stream()
                .map(this::mapToRoleResponse)
                .collect(Collectors.toList());
    }

    @Override
    public List<PermissionResponse> getAllPermissions() {
        return permisoRepository.findAll().stream()
                .map(this::mapToPermissionResponse)
                .collect(Collectors.toList());
    }

    private RoleResponse mapToRoleResponse(Rol rol) {
        Set<String> codigosPermisos = rol.getRolPermisos().stream()
                .map(rp -> rp.getPermiso().getCodigoPermiso())
                .collect(Collectors.toSet());

        return new RoleResponse(
                rol.getIdRol(),
                rol.getNombreRol(),
                rol.getDescripcion(),
                codigosPermisos
        );
    }

    private PermissionResponse mapToPermissionResponse(Permiso permiso) {
        return new PermissionResponse(
                permiso.getIdPermiso(),
                permiso.getCodigoPermiso(),
                permiso.getDescripcion(),
                permiso.getModulo()
        );
    }
}
