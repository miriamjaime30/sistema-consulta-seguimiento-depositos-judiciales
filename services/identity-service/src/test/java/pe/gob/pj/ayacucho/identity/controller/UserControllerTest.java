package pe.gob.pj.ayacucho.identity.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import pe.gob.pj.ayacucho.identity.config.SecurityConfig;
import pe.gob.pj.ayacucho.identity.dto.user.AssignRolesRequest;
import pe.gob.pj.ayacucho.identity.dto.user.BeneficiaryEligibilityResponse;
import pe.gob.pj.ayacucho.identity.dto.user.CreateUserRequest;
import pe.gob.pj.ayacucho.identity.dto.user.UpdateUserRequest;
import pe.gob.pj.ayacucho.identity.dto.user.UpdateUserStatusRequest;
import pe.gob.pj.ayacucho.identity.dto.user.UserResponse;
import pe.gob.pj.ayacucho.identity.exception.BusinessRuleException;
import pe.gob.pj.ayacucho.identity.exception.GlobalExceptionHandler;
import pe.gob.pj.ayacucho.identity.exception.RoleNotFoundException;
import pe.gob.pj.ayacucho.identity.exception.UserAlreadyExistsException;
import pe.gob.pj.ayacucho.identity.exception.UserNotFoundException;
import pe.gob.pj.ayacucho.identity.security.JwtAccessDeniedHandler;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationEntryPoint;
import pe.gob.pj.ayacucho.identity.security.JwtAuthenticationFilter;
import pe.gob.pj.ayacucho.identity.security.RsaKeyProvider;
import pe.gob.pj.ayacucho.identity.security.TokenService;
import pe.gob.pj.ayacucho.identity.service.UserService;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = UserController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        JwtAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@DisplayName("Pruebas Web MVC: UserController y Autorización RBAC (TASK-ID-15)")
class UserControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private UserService userService;

    @MockBean
    private TokenService tokenService;

    @MockBean
    private RsaKeyProvider rsaKeyProvider;

    private static final String BASE_URL = "/api/v1/users";

    @Nested
    @DisplayName("1. Control de acceso y autorización RBAC")
    class AuthorizationTests {

        @Test
        @DisplayName("Sin autenticación retorna HTTP 401 Unauthorized con RFC 7807")
        void unauthenticatedReturns401() throws Exception {
            mockMvc.perform(get(BASE_URL))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/unauthorized")))
                    .andExpect(jsonPath("$.status", is(401)));
        }

        @Test
        @WithMockUser(authorities = "DEPOSITO_REGISTRAR")
        @DisplayName("Usuario sin rol ADMINISTRADOR ni USUARIO_CREAR recibe HTTP 403 al intentar crear usuario")
        void unauthorizedUserGets403OnCreateUser() throws Exception {
            CreateUserRequest request = new CreateUserRequest(
                    "Carlos", "Perez", "cperez", "fixture-user-018@example.test", "ClaveSegura2026!", null
            );

            mockMvc.perform(post(BASE_URL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/forbidden")))
                    .andExpect(jsonPath("$.status", is(403)));
        }

        @Test
        @WithMockUser(authorities = "DEPOSITO_REGISTRAR")
        @DisplayName("Usuario sin rol ADMINISTRADOR recibe HTTP 403 al listar usuarios")
        void unauthorizedUserGets403OnListUsers() throws Exception {
            mockMvc.perform(get(BASE_URL))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/forbidden")))
                    .andExpect(jsonPath("$.status", is(403)));
        }
    }

    @Nested
    @DisplayName("2. Alta de usuarios (POST /api/v1/users)")
    class CreateUserEndpointsTests {

        @Test
        @WithMockUser(authorities = "USUARIO_CREAR")
        @DisplayName("Con permiso USUARIO_CREAR crea usuario y retorna HTTP 201 Created con cabecera Location")
        void createUserWithPermissionReturns201() throws Exception {
            UUID newId = UUID.randomUUID();
            CreateUserRequest request = new CreateUserRequest(
                    "Carlos", "Perez", "cperez", "fixture-user-018@example.test", "ClaveSegura2026!", Set.of("PERSONAL_JUDICIAL")
            );

            UserResponse response = new UserResponse(
                    newId, "Carlos", "Perez", "cperez", "fixture-user-018@example.test", true,
                    Set.of("PERSONAL_JUDICIAL"), Instant.now(), Instant.now()
            );

            when(userService.createUser(any(CreateUserRequest.class), any(), any())).thenReturn(response);

            mockMvc.perform(post(BASE_URL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isCreated())
                    .andExpect(header().string("Location", "http://localhost/api/v1/users/" + newId))
                    .andExpect(jsonPath("$.idUsuario", is(newId.toString())))
                    .andExpect(jsonPath("$.username", is("cperez")))
                    .andExpect(jsonPath("$.correo", is("fixture-user-018@example.test")))
                    .andExpect(jsonPath("$.estado", is(true)))
                    .andExpect(jsonPath("$.roles[0]", is("PERSONAL_JUDICIAL")));
        }

        @Test
        @WithMockUser(roles = "ADMINISTRADOR")
        @DisplayName("Validación Bean Validation: campos inválidos retornan HTTP 400 con RFC 7807 y lista de errores")
        void invalidRequestBodyReturns400() throws Exception {
            CreateUserRequest invalidRequest = new CreateUserRequest(
                    "", "", "usr@", "correo-invalido", "corta", null
            );

            mockMvc.perform(post(BASE_URL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(invalidRequest)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type", is("urn:pj-ayacucho:problem:invalid-request")))
                    .andExpect(jsonPath("$.status", is(400)))
                    .andExpect(jsonPath("$.invalidParams").exists());
        }

        @Test
        @WithMockUser(roles = "ADMINISTRADOR")
        @DisplayName("Duplicidad de usuario o correo retorna HTTP 409 Conflict")
        void duplicateUserReturns409() throws Exception {
            CreateUserRequest request = new CreateUserRequest(
                    "Carlos", "Perez", "cperez", "fixture-user-018@example.test", "ClaveSegura2026!", null
            );

            when(userService.createUser(any(), any(), any()))
                    .thenThrow(new UserAlreadyExistsException("El nombre de usuario 'cperez' ya se encuentra registrado."));

            mockMvc.perform(post(BASE_URL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type", is("urn:pj-ayacucho:problem:user-already-exists")))
                    .andExpect(jsonPath("$.status", is(409)))
                    .andExpect(jsonPath("$.detail", is("El nombre de usuario 'cperez' ya se encuentra registrado.")));
        }
    }

    @Nested
    @DisplayName("3. Consulta de usuarios (GET /api/v1/users)")
    class QueryUserEndpointsTests {

        @Test
        @WithMockUser(roles = "ADMINISTRADOR")
        @DisplayName("Administrador lista usuarios paginados exitosamente (HTTP 200)")
        void adminListsUsers() throws Exception {
            UUID id = UUID.randomUUID();
            UserResponse user = new UserResponse(
                    id, "Ana", "Torres", "atorres", "fixture-user-008@example.test", true,
                    Set.of("ADMINISTRADOR"), Instant.now(), Instant.now()
            );

            when(userService.listUsers(any())).thenReturn(new PageImpl<>(List.of(user), PageRequest.of(0, 20), 1));

            mockMvc.perform(get(BASE_URL))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].username", is("atorres")))
                    .andExpect(jsonPath("$.totalElements", is(1)));
        }

        @Test
        @WithMockUser(roles = "ADMINISTRADOR")
        @DisplayName("Usuario no encontrado retorna HTTP 404 Not Found")
        void userNotFoundReturns404() throws Exception {
            UUID notFoundId = UUID.randomUUID();
            when(userService.getUserById(notFoundId))
                    .thenThrow(new UserNotFoundException("Usuario no encontrado con ID: " + notFoundId));

            mockMvc.perform(get(BASE_URL + "/" + notFoundId))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.type", is("urn:pj-ayacucho:problem:user-not-found")))
                    .andExpect(jsonPath("$.status", is(404)));
        }
    }

    @Nested
    @DisplayName("4. Modificación de datos y estado (PUT, PATCH)")
    class UpdateEndpointsTests {

        @Test
        @WithMockUser(authorities = "USUARIO_MODIFICAR")
        @DisplayName("Con USUARIO_MODIFICAR actualiza datos y retorna HTTP 200 OK")
        void updateUserReturns200() throws Exception {
            UUID id = UUID.randomUUID();
            UpdateUserRequest request = new UpdateUserRequest("Carlos Alberto", "Perez Gomez", "fixture-user-015@example.test");
            UserResponse response = new UserResponse(
                    id, "Carlos Alberto", "Perez Gomez", "cperez", "fixture-user-015@example.test", true,
                    Set.of("PERSONAL_JUDICIAL"), Instant.now(), Instant.now()
            );

            when(userService.updateUser(eq(id), any(), any(), any())).thenReturn(response);

            mockMvc.perform(put(BASE_URL + "/" + id)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nombres", is("Carlos Alberto")))
                    .andExpect(jsonPath("$.correo", is("fixture-user-015@example.test")));
        }

        @Test
        @WithMockUser(authorities = "USUARIO_MODIFICAR")
        @DisplayName("Actualizar estado de usuario retorna HTTP 200 OK")
        void updateUserStatusReturns200() throws Exception {
            UUID id = UUID.randomUUID();
            UpdateUserStatusRequest request = new UpdateUserStatusRequest(false);
            UserResponse response = new UserResponse(
                    id, "Carlos", "Perez", "cperez", "fixture-user-018@example.test", false,
                    Set.of("PERSONAL_JUDICIAL"), Instant.now(), Instant.now()
            );

            when(userService.updateUserStatus(eq(id), any(), any(), any())).thenReturn(response);

            mockMvc.perform(patch(BASE_URL + "/" + id + "/status")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.estado", is(false)));
        }

        @Test
        @WithMockUser(authorities = "USUARIO_MODIFICAR")
        @DisplayName("Intento de auto-desactivación o pérdida de último admin retorna HTTP 409 Conflict")
        void businessRuleViolationReturns409() throws Exception {
            UUID id = UUID.randomUUID();
            UpdateUserStatusRequest request = new UpdateUserStatusRequest(false);

            when(userService.updateUserStatus(eq(id), any(), any(), any()))
                    .thenThrow(new BusinessRuleException("No está permitido que un usuario desactive su propia cuenta."));

            mockMvc.perform(patch(BASE_URL + "/" + id + "/status")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type", is("urn:pj-ayacucho:problem:business-rule-violation")))
                    .andExpect(jsonPath("$.status", is(409)))
                    .andExpect(jsonPath("$.detail", is("No está permitido que un usuario desactive su propia cuenta.")));
        }
    }

    @Nested
    @DisplayName("5. Asignación de roles (PUT /api/v1/users/{id}/roles)")
    class AssignRolesEndpointsTests {

        @Test
        @WithMockUser(roles = "ADMINISTRADOR")
        @DisplayName("Administrador asigna roles exitosamente (HTTP 200)")
        void adminAssignsRoles() throws Exception {
            UUID id = UUID.randomUUID();
            AssignRolesRequest request = new AssignRolesRequest(Set.of("PERSONAL_VALIDADOR"));
            UserResponse response = new UserResponse(
                    id, "Carlos", "Perez", "cperez", "fixture-user-018@example.test", true,
                    Set.of("PERSONAL_VALIDADOR"), Instant.now(), Instant.now()
            );

            when(userService.assignRoles(eq(id), any(), any(), any())).thenReturn(response);

            mockMvc.perform(put(BASE_URL + "/" + id + "/roles")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.roles[0]", is("PERSONAL_VALIDADOR")));
        }

        @Test
        @WithMockUser(authorities = "USUARIO_MODIFICAR")
        @DisplayName("Usuario con solo USUARIO_MODIFICAR es rechazado con HTTP 403 al intentar asignar roles")
        void userWithOnlyUsuarioModificarGets403OnAssignRoles() throws Exception {
            UUID id = UUID.randomUUID();
            AssignRolesRequest request = new AssignRolesRequest(Set.of("PERSONAL_VALIDADOR"));

            mockMvc.perform(put(BASE_URL + "/" + id + "/roles")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/forbidden")))
                    .andExpect(jsonPath("$.status", is(403)));
        }

        @Test
        @WithMockUser(roles = "ADMINISTRADOR")
        @DisplayName("Rol inexistente retorna HTTP 404 Not Found")
        void roleNotFoundReturns404() throws Exception {
            UUID id = UUID.randomUUID();
            AssignRolesRequest request = new AssignRolesRequest(Set.of("ROL_INEXISTENTE"));

            when(userService.assignRoles(eq(id), any(), any(), any()))
                    .thenThrow(new RoleNotFoundException("El rol 'ROL_INEXISTENTE' no existe."));

            mockMvc.perform(put(BASE_URL + "/" + id + "/roles")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.type", is("urn:pj-ayacucho:problem:role-not-found")))
                    .andExpect(jsonPath("$.status", is(404)));
        }
    }

    @Nested
    @DisplayName("6. Verificación de elegibilidad de beneficiario (GET /api/v1/users/{id}/beneficiary-eligibility)")
    class BeneficiaryEligibilityEndpointsTests {

        @Test
        @DisplayName("Sin autenticación retorna HTTP 401")
        void unauthenticatedReturns401() throws Exception {
            mockMvc.perform(get(BASE_URL + "/" + UUID.randomUUID() + "/beneficiary-eligibility"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @WithMockUser(roles = "ADMINISTRADOR")
        @DisplayName("ADMINISTRADOR sin permiso BENEFICIARIO_VINCULAR_USUARIO es rechazado con HTTP 403 (sin bypass)")
        void adminWithoutLinkingPermissionGets403() throws Exception {
            mockMvc.perform(get(BASE_URL + "/" + UUID.randomUUID() + "/beneficiary-eligibility"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.type", is("https://pj.ayacucho.gob.pe/errors/forbidden")))
                    .andExpect(jsonPath("$.status", is(403)));
        }

        @Test
        @WithMockUser(authorities = {"DEPOSITO_VALIDAR", "BENEFICIARIO_EXPEDIENTE_CONSULTAR"})
        @DisplayName("Otros roles sin BENEFICIARIO_VINCULAR_USUARIO reciben HTTP 403")
        void otherAuthoritiesGet403() throws Exception {
            mockMvc.perform(get(BASE_URL + "/" + UUID.randomUUID() + "/beneficiary-eligibility"))
                    .andExpect(status().isForbidden());
        }

        @Test
        @WithMockUser(authorities = "BENEFICIARIO_VINCULAR_USUARIO")
        @DisplayName("Con BENEFICIARIO_VINCULAR_USUARIO retorna únicamente los 4 campos mínimos sin listado de roles")
        void withPermissionReturnsMinimalEligibilityDto() throws Exception {
            UUID targetId = UUID.randomUUID();
            BeneficiaryEligibilityResponse dto = new BeneficiaryEligibilityResponse(
                    targetId, true, true, true
            );

            when(userService.getBeneficiaryEligibility(targetId)).thenReturn(dto);

            mockMvc.perform(get(BASE_URL + "/" + targetId + "/beneficiary-eligibility"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.idUsuario", is(targetId.toString())))
                    .andExpect(jsonPath("$.activo", is(true)))
                    .andExpect(jsonPath("$.tieneRolBeneficiario", is(true)))
                    .andExpect(jsonPath("$.soloRolBeneficiario", is(true)))
                    .andExpect(jsonPath("$.roles").doesNotExist())
                    .andExpect(jsonPath("$.correo").doesNotExist())
                    .andExpect(jsonPath("$.username").doesNotExist());
        }

        @Test
        @WithMockUser(authorities = "BENEFICIARIO_VINCULAR_USUARIO")
        @DisplayName("Usuario inexistente retorna HTTP 404 RFC 7807")
        void nonExistentUserReturns404() throws Exception {
            UUID missingId = UUID.randomUUID();
            when(userService.getBeneficiaryEligibility(missingId))
                    .thenThrow(new UserNotFoundException("Usuario no encontrado"));

            mockMvc.perform(get(BASE_URL + "/" + missingId + "/beneficiary-eligibility"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status", is(404)));
        }
    }

    @Nested
    @DisplayName("7. Referencias de actores para trazabilidad (GET /api/v1/users/referencias) — TASK-UX-03")
    class UserReferencesEndpointTests {

        @Test
        @DisplayName("Sin autenticación retorna HTTP 401")
        void unauthenticatedReturns401() throws Exception {
            mockMvc.perform(get(BASE_URL + "/referencias").param("ids", UUID.randomUUID().toString()))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @WithMockUser(authorities = "BENEFICIARIO_EXPEDIENTE_CONSULTAR")
        @DisplayName("Un beneficiario (sin permisos judiciales internos) recibe HTTP 403")
        void beneficiarioGets403() throws Exception {
            mockMvc.perform(get(BASE_URL + "/referencias").param("ids", UUID.randomUUID().toString()))
                    .andExpect(status().isForbidden());
        }

        @Test
        @WithMockUser(authorities = "DEPOSITO_VALIDAR")
        @DisplayName("TASK-UX-03C (D3): con permiso judicial retorna solo idUsuario y nombreCompleto (sin username)")
        void withJudicialPermissionReturnsMinimalReference() throws Exception {
            UUID id = UUID.randomUUID();
            when(userService.getUserReferences(any())).thenReturn(List.of(
                    new pe.gob.pj.ayacucho.identity.dto.user.UserReferenceResponse(id, "Rosa Quispe")));

            mockMvc.perform(get(BASE_URL + "/referencias").param("ids", id.toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].idUsuario", is(id.toString())))
                    .andExpect(jsonPath("$[0].nombreCompleto", is("Rosa Quispe")))
                    .andExpect(jsonPath("$[0].username").doesNotExist())
                    .andExpect(jsonPath("$[0].correo").doesNotExist())
                    .andExpect(jsonPath("$[0].roles").doesNotExist());
        }

        @ParameterizedTest
        @ValueSource(strings = {"DEPOSITO_REGISTRAR", "DEPOSITO_VALIDAR", "ASOCIACION_CONSULTAR",
                "ASOCIACION_REVOCAR_SOLICITAR", "ASOCIACION_REVOCAR_VALIDAR", "EXPEDIENTE_CONSULTAR"})
        @DisplayName("TASK-UX-03C (D3): cada permiso judicial que consulta trazabilidad está autorizado")
        void eachJudicialAuthorityIsAllowed(String authority) throws Exception {
            when(userService.getUserReferences(any())).thenReturn(List.of());
            mockMvc.perform(get(BASE_URL + "/referencias").param("ids", UUID.randomUUID().toString())
                            .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                                    .user("u").authorities(new org.springframework.security.core.authority
                                            .SimpleGrantedAuthority(authority))))
                    .andExpect(status().isOk());
        }

        @Test
        @WithMockUser(authorities = {"USUARIO_LISTAR", "BENEFICIARIO_VINCULAR_USUARIO"})
        @DisplayName("TASK-UX-03C (D3): permisos ajenos a la trazabilidad judicial reciben HTTP 403 sin consultar")
        void unrelatedAuthoritiesGet403() throws Exception {
            mockMvc.perform(get(BASE_URL + "/referencias").param("ids", UUID.randomUUID().toString()))
                    .andExpect(status().isForbidden());
            org.mockito.Mockito.verifyNoInteractions(userService);
        }

        @Test
        @WithMockUser(authorities = "ASOCIACION_CONSULTAR")
        @DisplayName("Más de 50 identificadores retorna HTTP 400")
        void tooManyIdsReturns400() throws Exception {
            String ids = String.join(",", java.util.stream.Stream.generate(() -> UUID.randomUUID().toString())
                    .limit(51).toList());
            mockMvc.perform(get(BASE_URL + "/referencias").param("ids", ids))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @WithMockUser(authorities = "ASOCIACION_CONSULTAR")
        @DisplayName("Un identificador mal formado retorna HTTP 400")
        void malformedIdReturns400() throws Exception {
            mockMvc.perform(get(BASE_URL + "/referencias").param("ids", "no-es-uuid"))
                    .andExpect(status().isBadRequest());
        }
    }
}
