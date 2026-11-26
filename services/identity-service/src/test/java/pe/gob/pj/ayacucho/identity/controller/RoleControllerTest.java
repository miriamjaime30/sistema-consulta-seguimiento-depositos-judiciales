package pe.gob.pj.ayacucho.identity.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import pe.gob.pj.ayacucho.identity.config.SecurityConfig;
import pe.gob.pj.ayacucho.identity.dto.role.PermissionResponse;
import pe.gob.pj.ayacucho.identity.dto.role.RoleResponse;
import pe.gob.pj.ayacucho.identity.exception.GlobalExceptionHandler;
import pe.gob.pj.ayacucho.identity.security.JwtAccessDeniedHandler;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationEntryPoint;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationFilter;
import pe.gob.pj.ayacucho.identity.security.RsaKeyProvider;
import pe.gob.pj.ayacucho.identity.security.TokenService;
import pe.gob.pj.ayacucho.identity.service.RoleService;

import java.util.List;
import java.util.Set;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = RoleController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        JwtAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@DisplayName("Pruebas Web MVC: RoleController y Autorización RBAC (TASK-ID-15)")
class RoleControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private RoleService roleService;

    @MockBean
    private TokenService tokenService;

    @MockBean
    private RsaKeyProvider rsaKeyProvider;

    @Test
    @DisplayName("Sin autenticación retorna HTTP 401 Unauthorized")
    void unauthenticatedReturns401() throws Exception {
        mockMvc.perform(get("/api/v1/roles"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)));
    }

    @Test
    @WithMockUser(roles = "PERSONAL_JUDICIAL")
    @DisplayName("Usuario sin rol ADMINISTRADOR recibe HTTP 403 Forbidden")
    void nonAdminReturns403() throws Exception {
        mockMvc.perform(get("/api/v1/roles"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)));
    }

    @Test
    @WithMockUser(roles = "ADMINISTRADOR")
    @DisplayName("Administrador consulta catálogo de roles exitosamente (HTTP 200)")
    void adminGetsRoles() throws Exception {
        RoleResponse r1 = new RoleResponse(1, "ADMINISTRADOR", "Admin desc", Set.of("USUARIO_CREAR"));
        when(roleService.getAllRoles()).thenReturn(List.of(r1));

        mockMvc.perform(get("/api/v1/roles"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].nombreRol", is("ADMINISTRADOR")));
    }

    @Test
    @WithMockUser(roles = "ADMINISTRADOR")
    @DisplayName("Administrador consulta catálogo de permisos exitosamente (HTTP 200)")
    void adminGetsPermissions() throws Exception {
        PermissionResponse p1 = new PermissionResponse(1, "USUARIO_CREAR", "Crear usuario", "IDENTIDAD");
        when(roleService.getAllPermissions()).thenReturn(List.of(p1));

        mockMvc.perform(get("/api/v1/permissions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].codigoPermiso", is("USUARIO_CREAR")));
    }
}
