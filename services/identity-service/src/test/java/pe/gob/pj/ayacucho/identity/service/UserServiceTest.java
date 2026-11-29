package pe.gob.pj.ayacucho.identity.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.dto.user.AssignRolesRequest;
import pe.gob.pj.ayacucho.identity.dto.user.BeneficiaryEligibilityResponse;
import pe.gob.pj.ayacucho.identity.dto.user.CreateUserRequest;
import pe.gob.pj.ayacucho.identity.dto.user.UpdateUserRequest;
import pe.gob.pj.ayacucho.identity.dto.user.UpdateUserStatusRequest;
import pe.gob.pj.ayacucho.identity.dto.user.UserResponse;
import pe.gob.pj.ayacucho.identity.exception.BusinessRuleException;
import pe.gob.pj.ayacucho.identity.exception.RoleNotFoundException;
import pe.gob.pj.ayacucho.identity.exception.UserAlreadyExistsException;
import pe.gob.pj.ayacucho.identity.exception.UserNotFoundException;
import pe.gob.pj.ayacucho.identity.repository.RefreshTokenRepository;
import pe.gob.pj.ayacucho.identity.repository.RolRepository;
import pe.gob.pj.ayacucho.identity.repository.UsuarioRepository;
import pe.gob.pj.ayacucho.identity.security.UserPrincipal;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Pruebas Unitarias: UserService (TASK-ID-15, RF-04, RF-05, DT-06)")
class UserServiceTest {

    @Mock
    private UsuarioRepository usuarioRepository;

    @Mock
    private RolRepository rolRepository;

    @Mock
    private RefreshTokenRepository refreshTokenRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AuditoriaIdentityService auditoriaIdentityService;

    private UserServiceImpl userService;

    private UserPrincipal adminPrincipal;
    private UUID adminId;

    @BeforeEach
    void setUp() {
        userService = new UserServiceImpl(
                usuarioRepository,
                rolRepository,
                refreshTokenRepository,
                passwordEncoder,
                auditoriaIdentityService
        );

        adminId = UUID.randomUUID();
        adminPrincipal = new UserPrincipal(
                adminId,
                "admin.principal",
                "fixture-user-005@example.test",
                Set.of("ADMINISTRADOR"),
                Set.of("USUARIO_CREAR", "USUARIO_MODIFICAR")
        );
    }

    @Nested
    @DisplayName("1. Creación de usuarios internos (createUser)")
    class CreateUserTests {

        @Test
        @DisplayName("Crea usuario exitosamente con hash Argon2id, normalización en minúsculas y auditoría")
        void createUserSuccessWithArgon2id() {
            CreateUserRequest request = new CreateUserRequest(
                    "Carlos",
                    "Perez Lopez",
                    "  CPerez  ",
                    " fixture-user-018@example.test ",
                    "ClaveSegura2026!",
                    Set.of("PERSONAL_JUDICIAL")
            );

            when(usuarioRepository.existsByUsernameIgnoreCase("cperez")).thenReturn(false);
            when(usuarioRepository.existsByCorreoIgnoreCase("fixture-user-018@example.test")).thenReturn(false);
            when(passwordEncoder.encode("ClaveSegura2026!")).thenReturn("$argon2id$v=19$m=65536,t=3,p=1$stubbedHash");

            Rol rolJudicial = new Rol("PERSONAL_JUDICIAL", "Personal judicial");
            when(rolRepository.findByNombreRol("PERSONAL_JUDICIAL")).thenReturn(Optional.of(rolJudicial));

            when(usuarioRepository.save(any(Usuario.class))).thenAnswer(inv -> {
                Usuario u = inv.getArgument(0);
                u.setIdUsuario(UUID.randomUUID());
                u.setCreadoEn(Instant.now());
                u.setActualizadoEn(Instant.now());
                return u;
            });

            UserResponse response = userService.createUser(request, adminPrincipal, "10.0.0.1");

            assertThat(response).isNotNull();
            assertThat(response.username()).isEqualTo("cperez");
            assertThat(response.correo()).isEqualTo("fixture-user-018@example.test");
            assertThat(response.nombres()).isEqualTo("Carlos");
            assertThat(response.apellidos()).isEqualTo("Perez Lopez");
            assertThat(response.estado()).isTrue();
            assertThat(response.roles()).containsExactly("PERSONAL_JUDICIAL");

            verify(passwordEncoder).encode("ClaveSegura2026!");
            verify(auditoriaIdentityService).registrarEvento(
                    eq(adminId), eq("admin.principal"), eq("USUARIO_CREADO"),
                    eq("usuario"), anyString(), any(), eq("10.0.0.1")
            );
        }

        @Test
        @DisplayName("Rechaza username que contenga el carácter '@' (H-ID11-04)")
        void createUserRejectsAtSymbolInUsername() {
            CreateUserRequest request = new CreateUserRequest(
                    "Carlos", "Perez", "cperez@pj", "fixture-user-018@example.test", "ClaveSegura2026!", null
            );

            assertThatThrownBy(() -> userService.createUser(request, adminPrincipal, "10.0.0.1"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("no puede contener el carácter '@'");

            verify(usuarioRepository, never()).save(any());
        }

        @Test
        @DisplayName("Rechaza creación si el username ya existe ignorando mayúsculas (H-ID11-04)")
        void createUserRejectsDuplicateUsernameCaseInsensitive() {
            CreateUserRequest request = new CreateUserRequest(
                    "Carlos", "Perez", "CPEREZ", "fixture-user-025@example.test", "ClaveSegura2026!", null
            );

            when(usuarioRepository.existsByUsernameIgnoreCase("cperez")).thenReturn(true);

            assertThatThrownBy(() -> userService.createUser(request, adminPrincipal, "10.0.0.1"))
                    .isInstanceOf(UserAlreadyExistsException.class)
                    .hasMessageContaining("El nombre de usuario 'CPEREZ' ya se encuentra registrado");

            verify(usuarioRepository, never()).save(any());
        }

        @Test
        @DisplayName("Rechaza creación si el correo ya existe ignorando mayúsculas (H-ID11-04, DT-04)")
        void createUserRejectsDuplicateEmailCaseInsensitive() {
            CreateUserRequest request = new CreateUserRequest(
                    "Carlos", "Perez", "cperez", "fixture-user-020@example.test", "ClaveSegura2026!", null
            );

            when(usuarioRepository.existsByUsernameIgnoreCase("cperez")).thenReturn(false);
            when(usuarioRepository.existsByCorreoIgnoreCase("fixture-user-020@example.test")).thenReturn(true);

            assertThatThrownBy(() -> userService.createUser(request, adminPrincipal, "10.0.0.1"))
                    .isInstanceOf(UserAlreadyExistsException.class)
                    .hasMessageContaining("El correo electrónico 'fixture-user-020@example.test' ya se encuentra registrado");

            verify(usuarioRepository, never()).save(any());
        }

        @Test
        @DisplayName("Rechaza creación si un rol solicitado no existe en el catálogo")
        void createUserRejectsNonExistentRole() {
            CreateUserRequest request = new CreateUserRequest(
                    "Carlos", "Perez", "cperez", "fixture-user-018@example.test", "ClaveSegura2026!", Set.of("ROL_FANTASMA")
            );

            when(usuarioRepository.existsByUsernameIgnoreCase("cperez")).thenReturn(false);
            when(usuarioRepository.existsByCorreoIgnoreCase("fixture-user-018@example.test")).thenReturn(false);
            when(passwordEncoder.encode(anyString())).thenReturn("$argon2id$v=19$stub");
            when(rolRepository.findByNombreRol("ROL_FANTASMA")).thenReturn(Optional.empty());

            assertThatThrownBy(() -> userService.createUser(request, adminPrincipal, "10.0.0.1"))
                    .isInstanceOf(RoleNotFoundException.class)
                    .hasMessageContaining("El rol 'ROL_FANTASMA' no existe");

            verify(usuarioRepository, never()).save(any());
        }

        @Test
        @DisplayName("Control de escalamiento de privilegios: operador sin rol ADMINISTRADOR no puede asignar rol ADMINISTRADOR")
        void nonAdminCannotAssignAdminRoleOnCreateUser() {
            UserPrincipal nonAdminPrincipal = new UserPrincipal(
                    UUID.randomUUID(),
                    "operador.clerk",
                    "fixture-user-017@example.test",
                    Set.of("PERSONAL_JUDICIAL"),
                    Set.of("USUARIO_CREAR")
            );

            CreateUserRequest request = new CreateUserRequest(
                    "Nuevo", "Admin", "nadmin", "nfixture-user-005@example.test", "ClaveSegura2026!", Set.of("ADMINISTRADOR")
            );

            when(usuarioRepository.existsByUsernameIgnoreCase("nadmin")).thenReturn(false);
            when(usuarioRepository.existsByCorreoIgnoreCase("nfixture-user-005@example.test")).thenReturn(false);
            when(passwordEncoder.encode(anyString())).thenReturn("$argon2id$v=19$stub");

            assertThatThrownBy(() -> userService.createUser(request, nonAdminPrincipal, "10.0.0.1"))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("La asignación del rol ADMINISTRADOR requiere autorización de administrador");

            verify(usuarioRepository, never()).save(any());
        }
    }

    @Nested
    @DisplayName("2. Consulta y actualización de datos (listUsers, getUserById, updateUser)")
    class QueryAndUpdateTests {

        @Test
        @DisplayName("listUsers retorna página de usuarios mapeada")
        void listUsersReturnsMappedPage() {
            Usuario u = new Usuario("Maria", "Gomez", "mgomez", "fixture-user-021@example.test", "hash");
            u.setIdUsuario(UUID.randomUUID());
            Pageable pageable = PageRequest.of(0, 10);
            when(usuarioRepository.findAll(pageable)).thenReturn(new PageImpl<>(List.of(u)));

            Page<UserResponse> page = userService.listUsers(pageable);

            assertThat(page.getTotalElements()).isEqualTo(1);
            assertThat(page.getContent().get(0).username()).isEqualTo("mgomez");
        }

        @Test
        @DisplayName("getUserById retorna usuario si existe o lanza UserNotFoundException")
        void getUserByIdReturnsUserOrThrows() {
            UUID id = UUID.randomUUID();
            Usuario u = new Usuario("Maria", "Gomez", "mgomez", "fixture-user-021@example.test", "hash");
            u.setIdUsuario(id);
            when(usuarioRepository.findById(id)).thenReturn(Optional.of(u));

            UserResponse resp = userService.getUserById(id);
            assertThat(resp.idUsuario()).isEqualTo(id);

            UUID notFoundId = UUID.randomUUID();
            when(usuarioRepository.findById(notFoundId)).thenReturn(Optional.empty());
            assertThatThrownBy(() -> userService.getUserById(notFoundId))
                    .isInstanceOf(UserNotFoundException.class);
        }

        @Test
        @DisplayName("updateUser actualiza nombres, apellidos y correo validando unicidad")
        void updateUserSuccess() {
            UUID id = UUID.randomUUID();
            Usuario u = new Usuario("Maria", "Gomez", "mgomez", "fixture-user-021@example.test", "hash");
            u.setIdUsuario(id);
            when(usuarioRepository.findById(id)).thenReturn(Optional.of(u));
            when(usuarioRepository.existsByCorreoIgnoreCase("fixture-user-024@example.test")).thenReturn(false);
            when(usuarioRepository.save(any(Usuario.class))).thenAnswer(inv -> inv.getArgument(0));

            UpdateUserRequest request = new UpdateUserRequest("Maria Elena", "Gomez Silva", "fixture-user-024@example.test");
            UserResponse resp = userService.updateUser(id, request, adminPrincipal, "127.0.0.1");

            assertThat(resp.nombres()).isEqualTo("Maria Elena");
            assertThat(resp.apellidos()).isEqualTo("Gomez Silva");
            assertThat(resp.correo()).isEqualTo("fixture-user-024@example.test");
            verify(auditoriaIdentityService).registrarEvento(
                    eq(adminId), eq("admin.principal"), eq("USUARIO_MODIFICADO"),
                    eq("usuario"), eq(id.toString()), any(), eq("127.0.0.1")
            );
        }
    }

    @Nested
    @DisplayName("3. Activación, desactivación y revocación de refresh tokens (updateUserStatus)")
    class UserStatusTests {

        @Test
        @DisplayName("Protección contra auto-desactivación accidental: un operador no puede desactivar su propia cuenta")
        void preventsSelfDeactivation() {
            UpdateUserStatusRequest request = new UpdateUserStatusRequest(false);

            assertThatThrownBy(() -> userService.updateUserStatus(adminId, request, adminPrincipal, "127.0.0.1"))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("No está permitido que un usuario desactive su propia cuenta");

            verify(refreshTokenRepository, never()).revokeAllActiveTokensByUsuarioId(any());
            verify(usuarioRepository, never()).save(any());
        }

        @Test
        @DisplayName("Protección contra pérdida del último administrador: no permite desactivar al único admin activo")
        void preventsLastAdminDeactivation() {
            UUID targetAdminId = UUID.randomUUID();
            Usuario targetAdmin = new Usuario("Admin2", "Ap", "admin2", "fixture-user-004@example.test", "hash");
            targetAdmin.setIdUsuario(targetAdminId);
            targetAdmin.addRol(new Rol("ADMINISTRADOR", "Admin role"));
            targetAdmin.setEstado(true);

            when(usuarioRepository.findById(targetAdminId)).thenReturn(Optional.of(targetAdmin));
            when(rolRepository.findByNombreRolWithLock("ADMINISTRADOR")).thenReturn(Optional.of(new Rol("ADMINISTRADOR", "Admin role")));
            when(usuarioRepository.countActiveAdministrators()).thenReturn(1L);

            UpdateUserStatusRequest request = new UpdateUserStatusRequest(false);

            assertThatThrownBy(() -> userService.updateUserStatus(targetAdminId, request, adminPrincipal, "127.0.0.1"))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("No está permitido desactivar al único administrador activo del sistema");

            verify(refreshTokenRepository, never()).revokeAllActiveTokensByUsuarioId(any());
        }

        @Test
        @DisplayName("Desactivar cuenta revoca inmediatamente todos los refresh tokens en BD y registra auditoría")
        void deactivationRevokesRefreshTokensInDatabase() {
            UUID targetId = UUID.randomUUID();
            Usuario target = new Usuario("Validador", "Perez", "vjudicial", "fixture-user-034@example.test", "hash");
            target.setIdUsuario(targetId);
            target.addRol(new Rol("PERSONAL_VALIDADOR", "Validador"));
            target.setEstado(true);

            when(usuarioRepository.findById(targetId)).thenReturn(Optional.of(target));
            when(usuarioRepository.save(any(Usuario.class))).thenAnswer(inv -> inv.getArgument(0));

            UpdateUserStatusRequest request = new UpdateUserStatusRequest(false);
            UserResponse resp = userService.updateUserStatus(targetId, request, adminPrincipal, "127.0.0.1");

            assertThat(resp.estado()).isFalse();
            // Verificación obligatoria de revocación en PostgreSQL (DT-07)
            verify(refreshTokenRepository).revokeAllActiveTokensByUsuarioId(targetId);
            verify(auditoriaIdentityService).registrarEvento(
                    eq(adminId), eq("admin.principal"), eq("USUARIO_DESACTIVADO"),
                    eq("usuario"), eq(targetId.toString()), any(), eq("127.0.0.1")
            );
        }

        @Test
        @DisplayName("Activar cuenta cambia estado a true y registra auditoría")
        void activationUpdatesStatusToTrue() {
            UUID targetId = UUID.randomUUID();
            Usuario target = new Usuario("Validador", "Perez", "vjudicial", "fixture-user-034@example.test", "hash");
            target.setIdUsuario(targetId);
            target.setEstado(false);

            when(usuarioRepository.findById(targetId)).thenReturn(Optional.of(target));
            when(usuarioRepository.save(any(Usuario.class))).thenAnswer(inv -> inv.getArgument(0));

            UpdateUserStatusRequest request = new UpdateUserStatusRequest(true);
            UserResponse resp = userService.updateUserStatus(targetId, request, adminPrincipal, "127.0.0.1");

            assertThat(resp.estado()).isTrue();
            verify(refreshTokenRepository, never()).revokeAllActiveTokensByUsuarioId(any());
            verify(auditoriaIdentityService).registrarEvento(
                    eq(adminId), eq("admin.principal"), eq("USUARIO_ACTIVADO"),
                    eq("usuario"), eq(targetId.toString()), any(), eq("127.0.0.1")
            );
        }

        @Test
        @DisplayName("Simulación de concurrencia: segunda transacción serializada falla si detecta que la primera desactivó al penúltimo admin")
        void concurrentDeactivationFailsIfSecondLeavesNoAdmins() {
            UUID targetAdmin2Id = UUID.randomUUID();
            Usuario admin2 = new Usuario("Admin2", "Ap", "admin2", "fixture-user-004@example.test", "hash");
            admin2.setIdUsuario(targetAdmin2Id);
            admin2.addRol(new Rol("ADMINISTRADOR", "Admin"));
            admin2.setEstado(true);

            when(usuarioRepository.findById(targetAdmin2Id)).thenReturn(Optional.of(admin2));
            // Bloqueo pesimista concedido a la transacción 2
            when(rolRepository.findByNombreRolWithLock("ADMINISTRADOR"))
                    .thenReturn(Optional.of(new Rol("ADMINISTRADOR", "Admin")));
            // Pero tras el commit de la transacción 1, el conteo en BD es 1
            when(usuarioRepository.countActiveAdministrators()).thenReturn(1L);

            UpdateUserStatusRequest request = new UpdateUserStatusRequest(false);

            assertThatThrownBy(() -> userService.updateUserStatus(targetAdmin2Id, request, adminPrincipal, "127.0.0.1"))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("No está permitido desactivar al único administrador activo del sistema");

            verify(refreshTokenRepository, never()).revokeAllActiveTokensByUsuarioId(any());
            verify(usuarioRepository, never()).save(any());
        }

        @Test
        @DisplayName("Atomicidad: fallo durante la revocación de tokens aborta la desactivación")
        void tokenRevocationFailureAbortsDeactivation() {
            UUID targetId = UUID.randomUUID();
            Usuario target = new Usuario("Validador", "Perez", "vjudicial", "fixture-user-034@example.test", "hash");
            target.setIdUsuario(targetId);
            target.setEstado(true);

            when(usuarioRepository.findById(targetId)).thenReturn(Optional.of(target));
            org.mockito.Mockito.doThrow(new org.springframework.dao.DataIntegrityViolationException("Fallo en BD al revocar tokens"))
                    .when(refreshTokenRepository).revokeAllActiveTokensByUsuarioId(targetId);

            UpdateUserStatusRequest request = new UpdateUserStatusRequest(false);

            assertThatThrownBy(() -> userService.updateUserStatus(targetId, request, adminPrincipal, "127.0.0.1"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);

            verify(usuarioRepository, never()).save(any());
            verify(auditoriaIdentityService, never()).registrarEvento(any(), any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("Atomicidad: fallo durante la persistencia de auditoría propaga excepción garantizando rollback")
        void auditFailurePropagatesExceptionAbortingTransaction() {
            UUID targetId = UUID.randomUUID();
            Usuario target = new Usuario("Validador", "Perez", "vjudicial", "fixture-user-034@example.test", "hash");
            target.setIdUsuario(targetId);
            target.setEstado(true);

            when(usuarioRepository.findById(targetId)).thenReturn(Optional.of(target));
            when(usuarioRepository.save(any(Usuario.class))).thenAnswer(inv -> inv.getArgument(0));
            org.mockito.Mockito.doThrow(new org.springframework.dao.DataIntegrityViolationException("Fallo al insertar auditoría"))
                    .when(auditoriaIdentityService).registrarEvento(any(), any(), any(), any(), any(), any(), any());

            UpdateUserStatusRequest request = new UpdateUserStatusRequest(false);

            assertThatThrownBy(() -> userService.updateUserStatus(targetId, request, adminPrincipal, "127.0.0.1"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
    }

    @Nested
    @DisplayName("4. Asignación y revocación de roles (assignRoles)")
    class AssignRolesTests {

        @Test
        @DisplayName("Asigna roles correctamente y registra auditoría")
        void assignRolesSuccess() {
            UUID targetId = UUID.randomUUID();
            Usuario target = new Usuario("Usuario", "Prueba", "uprueba", "fixture-user-032@example.test", "hash");
            target.setIdUsuario(targetId);

            Rol rolJudicial = new Rol("PERSONAL_JUDICIAL", "Personal judicial");
            when(usuarioRepository.findById(targetId)).thenReturn(Optional.of(target));
            when(rolRepository.findByNombreRol("PERSONAL_JUDICIAL")).thenReturn(Optional.of(rolJudicial));
            when(usuarioRepository.save(any(Usuario.class))).thenAnswer(inv -> inv.getArgument(0));

            AssignRolesRequest request = new AssignRolesRequest(Set.of("PERSONAL_JUDICIAL"));
            UserResponse resp = userService.assignRoles(targetId, request, adminPrincipal, "127.0.0.1");

            assertThat(resp.roles()).containsExactly("PERSONAL_JUDICIAL");
            verify(auditoriaIdentityService).registrarEvento(
                    eq(adminId), eq("admin.principal"), eq("ROLES_ASIGNADOS"),
                    eq("usuario"), eq(targetId.toString()), any(), eq("127.0.0.1")
            );
        }

        @Test
        @DisplayName("Protección contra pérdida del último administrador por remoción de rol")
        void preventsRemovingAdminRoleFromLastAdmin() {
            UUID targetAdminId = UUID.randomUUID();
            Usuario targetAdmin = new Usuario("Admin2", "Ap", "admin2", "fixture-user-004@example.test", "hash");
            targetAdmin.setIdUsuario(targetAdminId);
            targetAdmin.addRol(new Rol("ADMINISTRADOR", "Admin role"));
            targetAdmin.setEstado(true);

            Rol rolJudicial = new Rol("PERSONAL_JUDICIAL", "Personal judicial");

            when(usuarioRepository.findById(targetAdminId)).thenReturn(Optional.of(targetAdmin));
            when(rolRepository.findByNombreRol("PERSONAL_JUDICIAL")).thenReturn(Optional.of(rolJudicial));
            when(rolRepository.findByNombreRolWithLock("ADMINISTRADOR")).thenReturn(Optional.of(new Rol("ADMINISTRADOR", "Admin role")));
            when(usuarioRepository.countActiveAdministrators()).thenReturn(1L);

            AssignRolesRequest request = new AssignRolesRequest(Set.of("PERSONAL_JUDICIAL")); // Quita ADMINISTRADOR

            assertThatThrownBy(() -> userService.assignRoles(targetAdminId, request, adminPrincipal, "127.0.0.1"))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("No está permitido remover el rol ADMINISTRADOR del único administrador activo");

            verify(usuarioRepository, never()).save(any());
        }

        @Test
        @DisplayName("Control de escalamiento de privilegios: operador sin rol ADMINISTRADOR no puede invocar assignRoles")
        void nonAdminCannotAssignRoles() {
            UserPrincipal nonAdminPrincipal = new UserPrincipal(
                    UUID.randomUUID(),
                    "operador.clerk",
                    "fixture-user-017@example.test",
                    Set.of("PERSONAL_JUDICIAL"),
                    Set.of("USUARIO_MODIFICAR")
            );

            UUID targetId = UUID.randomUUID();
            AssignRolesRequest request = new AssignRolesRequest(Set.of("PERSONAL_JUDICIAL"));

            assertThatThrownBy(() -> userService.assignRoles(targetId, request, nonAdminPrincipal, "127.0.0.1"))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("Solo un usuario con rol ADMINISTRADOR puede asignar o modificar roles");

            verify(usuarioRepository, never()).save(any());
        }

        @Test
        @DisplayName("Auditoría registra deltas específicos de roles agregados y revocados")
        @SuppressWarnings("unchecked")
        void assignRolesAuditsDeltasCorrectly() {
            UUID targetId = UUID.randomUUID();
            Usuario target = new Usuario("Usuario", "Prueba", "uprueba", "fixture-user-032@example.test", "hash");
            target.setIdUsuario(targetId);
            Rol rolValidador = new Rol("PERSONAL_VALIDADOR", "Validador");
            target.addRol(rolValidador);

            Rol rolJudicial = new Rol("PERSONAL_JUDICIAL", "Personal judicial");

            when(usuarioRepository.findById(targetId)).thenReturn(Optional.of(target));
            when(rolRepository.findByNombreRol("PERSONAL_JUDICIAL")).thenReturn(Optional.of(rolJudicial));
            when(usuarioRepository.save(any(Usuario.class))).thenAnswer(inv -> inv.getArgument(0));

            AssignRolesRequest request = new AssignRolesRequest(Set.of("PERSONAL_JUDICIAL"));
            UserResponse resp = userService.assignRoles(targetId, request, adminPrincipal, "127.0.0.1");

            assertThat(resp.roles()).containsExactly("PERSONAL_JUDICIAL");

            ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
            verify(auditoriaIdentityService).registrarEvento(
                    eq(adminId), eq("admin.principal"), eq("ROLES_ASIGNADOS"),
                    eq("usuario"), eq(targetId.toString()), captor.capture(), eq("127.0.0.1")
            );

            Map<String, Object> details = captor.getValue();
            assertThat((Set<String>) details.get("rolesAgregados")).containsExactly("PERSONAL_JUDICIAL");
            assertThat((Set<String>) details.get("rolesRevocados")).containsExactly("PERSONAL_VALIDADOR");
            assertThat(details.get("asignadoPor")).isEqualTo("admin.principal");
        }
    }

    @Nested
    @DisplayName("6. Elegibilidad para vinculación de beneficiario (getBeneficiaryEligibility)")
    class BeneficiaryEligibilityTests {

        @Test
        @DisplayName("Retorna elegible cuando el usuario está activo y tiene exclusivamente rol BENEFICIARIO")
        void returnsEligibleWhenActiveAndOnlyBeneficiaryRole() {
            UUID userId = UUID.randomUUID();
            Usuario usuario = new Usuario("Rosa", "Flores", "rflores", "rflores@example.test", "hash");
            usuario.setIdUsuario(userId);
            usuario.setEstado(true);
            usuario.addRol(new Rol("BENEFICIARIO", "Justiciable"));

            when(usuarioRepository.findById(userId)).thenReturn(Optional.of(usuario));

            BeneficiaryEligibilityResponse res = userService.getBeneficiaryEligibility(userId);

            assertThat(res.idUsuario()).isEqualTo(userId);
            assertThat(res.activo()).isTrue();
            assertThat(res.tieneRolBeneficiario()).isTrue();
            assertThat(res.soloRolBeneficiario()).isTrue();
        }

        @Test
        @DisplayName("Indica soloRolBeneficiario=false ante cuenta híbrida o usuario sin rol BENEFICIARIO y activo=false si inactivo")
        void detectsInactiveOrHybridOrInternalAccounts() {
            UUID hybridId = UUID.randomUUID();
            Usuario hybrid = new Usuario("Luis", "Gomez", "lgomez", "lgomez@example.test", "hash");
            hybrid.setIdUsuario(hybridId);
            hybrid.setEstado(true);
            hybrid.addRol(new Rol("BENEFICIARIO", "Justiciable"));
            hybrid.addRol(new Rol("PERSONAL_JUDICIAL", "Staff"));

            when(usuarioRepository.findById(hybridId)).thenReturn(Optional.of(hybrid));

            BeneficiaryEligibilityResponse hybridRes = userService.getBeneficiaryEligibility(hybridId);
            assertThat(hybridRes.activo()).isTrue();
            assertThat(hybridRes.tieneRolBeneficiario()).isTrue();
            assertThat(hybridRes.soloRolBeneficiario()).isFalse();

            UUID inactiveId = UUID.randomUUID();
            Usuario inactive = new Usuario("Ana", "Quispe", "aquispe", "aquispe@example.test", "hash");
            inactive.setIdUsuario(inactiveId);
            inactive.setEstado(false);
            inactive.addRol(new Rol("BENEFICIARIO", "Justiciable"));

            when(usuarioRepository.findById(inactiveId)).thenReturn(Optional.of(inactive));

            BeneficiaryEligibilityResponse inactiveRes = userService.getBeneficiaryEligibility(inactiveId);
            assertThat(inactiveRes.activo()).isFalse();
            assertThat(inactiveRes.tieneRolBeneficiario()).isTrue();
            assertThat(inactiveRes.soloRolBeneficiario()).isTrue();
        }

        @Test
        @DisplayName("Lanza UserNotFoundException si el usuario no existe")
        void throwsWhenUserNotFound() {
            UUID missingId = UUID.randomUUID();
            when(usuarioRepository.findById(missingId)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> userService.getBeneficiaryEligibility(missingId))
                    .isInstanceOf(UserNotFoundException.class);
        }
    }
}
