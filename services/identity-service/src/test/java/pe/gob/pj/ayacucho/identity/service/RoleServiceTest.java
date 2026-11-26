package pe.gob.pj.ayacucho.identity.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pe.gob.pj.ayacucho.identity.domain.Permiso;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.domain.RolPermiso;
import pe.gob.pj.ayacucho.identity.dto.role.PermissionResponse;
import pe.gob.pj.ayacucho.identity.dto.role.RoleResponse;
import pe.gob.pj.ayacucho.identity.repository.PermisoRepository;
import pe.gob.pj.ayacucho.identity.repository.RolRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Pruebas Unitarias: RoleService (TASK-ID-15, RF-05)")
class RoleServiceTest {

    @Mock
    private RolRepository rolRepository;

    @Mock
    private PermisoRepository permisoRepository;

    private RoleServiceImpl roleService;

    @BeforeEach
    void setUp() {
        roleService = new RoleServiceImpl(rolRepository, permisoRepository);
    }

    @Test
    @DisplayName("getAllRoles retorna lista de roles con sus respectivos permisos")
    void getAllRolesReturnsMappedRoles() {
        Rol rolAdmin = new Rol("ADMINISTRADOR", "Admin desc");
        Permiso p1 = new Permiso("USUARIO_CREAR", "Crear usuario", "IDENTIDAD");
        rolAdmin.getRolPermisos().add(new RolPermiso(rolAdmin, p1));

        when(rolRepository.findAll()).thenReturn(List.of(rolAdmin));

        List<RoleResponse> result = roleService.getAllRoles();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).nombreRol()).isEqualTo("ADMINISTRADOR");
        assertThat(result.get(0).permisos()).containsExactly("USUARIO_CREAR");
    }

    @Test
    @DisplayName("getAllPermissions retorna catálogo de permisos")
    void getAllPermissionsReturnsMappedPermissions() {
        Permiso p1 = new Permiso("USUARIO_CREAR", "Crear usuario", "IDENTIDAD");
        when(permisoRepository.findAll()).thenReturn(List.of(p1));

        List<PermissionResponse> result = roleService.getAllPermissions();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).codigoPermiso()).isEqualTo("USUARIO_CREAR");
        assertThat(result.get(0).modulo()).isEqualTo("IDENTIDAD");
    }
}
