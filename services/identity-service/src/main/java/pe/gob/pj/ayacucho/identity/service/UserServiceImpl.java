package pe.gob.pj.ayacucho.identity.service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Implementación de {@link UserService} para administración integral de usuarios internos (TASK-ID-15).
 * <p>
 * Reglas de diseño aplicadas:
 * <ul>
 *   <li>Hashing de contraseñas exclusivamente mediante {@link PasswordEncoder} configurado con Argon2id (DT-06).</li>
 *   <li>Normalización case-insensitive y unicidad estricta en 'username' y 'correo' (H-ID11-04).</li>
 *   <li>Prohibición del carácter '@' en el nombre de usuario para garantizar disyunción con correos.</li>
 *   <li>Revocación persistente inmediata de refresh tokens al desactivar lógicamente una cuenta (DT-07).</li>
 *   <li>Protección frente a auto-desactivación accidental y pérdida del último administrador activo.</li>
 *   <li>Auditoría inmutable de cada mutación sin registrar jamás contraseñas ni secretos (AC-01, RNF-SEC-06).</li>
 * </ul>
 */
@Service
public class UserServiceImpl implements UserService {

    private static final String ROLE_ADMIN_NAME = "ADMINISTRADOR";
    private static final String ROLE_BENEFICIARIO_NAME = "BENEFICIARIO";

    private final UsuarioRepository usuarioRepository;
    private final RolRepository rolRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditoriaIdentityService auditoriaIdentityService;

    public UserServiceImpl(
            UsuarioRepository usuarioRepository,
            RolRepository rolRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            AuditoriaIdentityService auditoriaIdentityService) {
        this.usuarioRepository = Objects.requireNonNull(usuarioRepository, "usuarioRepository no puede ser nulo");
        this.rolRepository = Objects.requireNonNull(rolRepository, "rolRepository no puede ser nulo");
        this.refreshTokenRepository = Objects.requireNonNull(refreshTokenRepository, "refreshTokenRepository no puede ser nulo");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder no puede ser nulo");
        this.auditoriaIdentityService = Objects.requireNonNull(auditoriaIdentityService, "auditoriaIdentityService no puede ser nulo");
    }

    @Override
    @Transactional
    public UserResponse createUser(CreateUserRequest request, UserPrincipal currentUser, String ipAddress) {
        Objects.requireNonNull(request, "request no puede ser nulo");

        String rawUsername = request.username().trim();
        if (rawUsername.contains("@")) {
            throw new IllegalArgumentException("El nombre de usuario no puede contener el carácter '@'");
        }
        String normalizedUsername = rawUsername.toLowerCase(Locale.ROOT);
        String normalizedEmail = request.correo().trim().toLowerCase(Locale.ROOT);

        if (usuarioRepository.existsByUsernameIgnoreCase(normalizedUsername)) {
            throw new UserAlreadyExistsException("El nombre de usuario '" + rawUsername + "' ya se encuentra registrado.");
        }
        if (usuarioRepository.existsByCorreoIgnoreCase(normalizedEmail)) {
            throw new UserAlreadyExistsException("El correo electrónico '" + normalizedEmail + "' ya se encuentra registrado.");
        }

        // Hashing de contraseña con Argon2id (DT-06)
        String passwordHash = passwordEncoder.encode(request.password());

        Usuario usuario = new Usuario(
                request.nombres().trim(),
                request.apellidos().trim(),
                normalizedUsername,
                normalizedEmail,
                passwordHash
        );

        UUID operatorId = currentUser != null ? currentUser.idUsuario() : null;
        String operatorUsername = currentUser != null ? currentUser.username() : "SYSTEM";
        boolean isOperatorAdmin = currentUser != null && currentUser.roles() != null &&
                currentUser.roles().contains(ROLE_ADMIN_NAME);

        if (request.roles() != null && !request.roles().isEmpty()) {
            // Protección contra escalamiento de privilegios: solo un ADMINISTRADOR puede asignar el rol ADMINISTRADOR
            boolean assignsAdmin = request.roles().stream()
                    .anyMatch(r -> r != null && ROLE_ADMIN_NAME.equalsIgnoreCase(r.trim()));
            if (assignsAdmin && !isOperatorAdmin) {
                throw new BusinessRuleException("La asignación del rol ADMINISTRADOR requiere autorización de administrador.");
            }

            for (String roleName : request.roles()) {
                if (roleName != null && !roleName.isBlank()) {
                    String trimmedRole = roleName.trim().toUpperCase(Locale.ROOT);
                    Rol rol = rolRepository.findByNombreRol(trimmedRole)
                            .orElseThrow(() -> new RoleNotFoundException("El rol '" + roleName + "' no existe en el catálogo."));
                    usuario.addRol(rol, operatorId);
                }
            }
        }

        Usuario savedUser = usuarioRepository.save(usuario);

        auditoriaIdentityService.registrarEvento(
                operatorId,
                operatorUsername,
                "USUARIO_CREADO",
                "usuario",
                savedUser.getIdUsuario().toString(),
                Map.of(
                        "username", savedUser.getUsername(),
                        "correo", savedUser.getCorreo(),
                        "nombres", savedUser.getNombres(),
                        "apellidos", savedUser.getApellidos(),
                        "roles", savedUser.getRoles().stream().map(Rol::getNombreRol).collect(Collectors.toSet())
                ),
                ipAddress
        );

        return mapToUserResponse(savedUser);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<UserResponse> listUsers(Pageable pageable) {
        return usuarioRepository.findAll(pageable).map(this::mapToUserResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public UserResponse getUserById(UUID id) {
        Usuario usuario = usuarioRepository.findById(id)
                .orElseThrow(() -> new UserNotFoundException("Usuario no encontrado con ID: " + id));
        return mapToUserResponse(usuario);
    }

    @Override
    @Transactional(readOnly = true)
    public BeneficiaryEligibilityResponse getBeneficiaryEligibility(UUID id) {
        Usuario usuario = usuarioRepository.findById(id)
                .orElseThrow(() -> new UserNotFoundException("Usuario no encontrado con ID: " + id));
        Set<String> roleNames = usuario.getRoles().stream()
                .map(Rol::getNombreRol)
                .filter(Objects::nonNull)
                .map(r -> r.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        boolean tieneRolBeneficiario = roleNames.contains(ROLE_BENEFICIARIO_NAME);
        boolean soloRolBeneficiario = tieneRolBeneficiario && roleNames.size() == 1;
        return new BeneficiaryEligibilityResponse(
                usuario.getIdUsuario(),
                usuario.isEstado(),
                tieneRolBeneficiario,
                soloRolBeneficiario
        );
    }

    /**
     * TASK-UX-03 (H): solo se resuelven cuentas internas (con algún rol distinto de BENEFICIARIO); los actores de
     * las operaciones judiciales son siempre personal interno. Una cuenta de beneficiario no se revela por esta vía.
     */
    @Override
    @Transactional(readOnly = true)
    public java.util.List<pe.gob.pj.ayacucho.identity.dto.user.UserReferenceResponse> getUserReferences(
            java.util.Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return java.util.List.of();
        }
        return usuarioRepository.findAllById(new java.util.LinkedHashSet<>(ids)).stream()
                .filter(u -> u.getRoles().stream()
                        .map(Rol::getNombreRol)
                        .filter(Objects::nonNull)
                        .anyMatch(r -> !ROLE_BENEFICIARIO_NAME.equalsIgnoreCase(r.trim())))
                // TASK-UX-03C (D3): solo el nombre para mostrar; el nombre de usuario no se revela.
                .map(u -> new pe.gob.pj.ayacucho.identity.dto.user.UserReferenceResponse(
                        u.getIdUsuario(),
                        java.util.Optional.of(java.util.stream.Stream.of(u.getNombres(), u.getApellidos())
                                        .filter(Objects::nonNull)
                                        .map(String::trim)
                                        .filter(s -> !s.isEmpty())
                                        .collect(Collectors.joining(" ")))
                                .filter(s -> !s.isEmpty())
                                .orElse(null)))
                .toList();
    }

    @Override
    @Transactional
    public UserResponse updateUser(UUID id, UpdateUserRequest request, UserPrincipal currentUser, String ipAddress) {
        Objects.requireNonNull(request, "request no puede ser nulo");

        Usuario usuario = usuarioRepository.findById(id)
                .orElseThrow(() -> new UserNotFoundException("Usuario no encontrado con ID: " + id));

        String normalizedEmail = request.correo().trim().toLowerCase(Locale.ROOT);
        if (!normalizedEmail.equalsIgnoreCase(usuario.getCorreo())) {
            if (usuarioRepository.existsByCorreoIgnoreCase(normalizedEmail)) {
                throw new UserAlreadyExistsException("El correo electrónico '" + normalizedEmail + "' ya se encuentra registrado por otro usuario.");
            }
            usuario.setCorreo(normalizedEmail);
        }

        usuario.setNombres(request.nombres().trim());
        usuario.setApellidos(request.apellidos().trim());

        Usuario updatedUser = usuarioRepository.save(usuario);

        UUID operatorId = currentUser != null ? currentUser.idUsuario() : null;
        String operatorUsername = currentUser != null ? currentUser.username() : "SYSTEM";

        auditoriaIdentityService.registrarEvento(
                operatorId,
                operatorUsername,
                "USUARIO_MODIFICADO",
                "usuario",
                updatedUser.getIdUsuario().toString(),
                Map.of(
                        "username", updatedUser.getUsername(),
                        "correo", updatedUser.getCorreo(),
                        "nombres", updatedUser.getNombres(),
                        "apellidos", updatedUser.getApellidos()
                ),
                ipAddress
        );

        return mapToUserResponse(updatedUser);
    }

    @Override
    @Transactional
    public UserResponse updateUserStatus(UUID id, UpdateUserStatusRequest request, UserPrincipal currentUser, String ipAddress) {
        Objects.requireNonNull(request, "request no puede ser nulo");
        boolean nuevoEstado = request.estado();

        UUID operatorId = currentUser != null ? currentUser.idUsuario() : null;
        String operatorUsername = currentUser != null ? currentUser.username() : "SYSTEM";

        if (!nuevoEstado) {
            // Protección 1: Auto-desactivación accidental (validar antes de consultar BD)
            if (operatorId != null && operatorId.equals(id)) {
                throw new BusinessRuleException("No está permitido que un usuario desactive su propia cuenta.");
            }
        }

        Usuario usuario = usuarioRepository.findById(id)
                .orElseThrow(() -> new UserNotFoundException("Usuario no encontrado con ID: " + id));

        if (!nuevoEstado) {
            // Protección 2: Pérdida del último administrador bajo concurrencia (TASK-ID-15-R1 FASE 3)
            boolean isAdmin = usuario.getRoles().stream()
                    .anyMatch(r -> ROLE_ADMIN_NAME.equalsIgnoreCase(r.getNombreRol()));
            if (isAdmin && usuario.isEstado()) {
                // Bloqueo pesimista exclusivo (SELECT ... FOR UPDATE en PostgreSQL) para serializar transacciones concurrentes
                rolRepository.findByNombreRolWithLock(ROLE_ADMIN_NAME)
                        .orElseThrow(() -> new RoleNotFoundException("El rol '" + ROLE_ADMIN_NAME + "' no existe en el catálogo."));
                long activeAdmins = usuarioRepository.countActiveAdministrators();
                if (activeAdmins <= 1) {
                    throw new BusinessRuleException("No está permitido desactivar al único administrador activo del sistema.");
                }
            }

            usuario.setEstado(false);

            // Revocación persistente de todas las sesiones activas (refresh tokens) en PostgreSQL (DT-07)
            refreshTokenRepository.revokeAllActiveTokensByUsuarioId(id);

            Usuario savedUser = usuarioRepository.save(usuario);

            auditoriaIdentityService.registrarEvento(
                    operatorId,
                    operatorUsername,
                    "USUARIO_DESACTIVADO",
                    "usuario",
                    savedUser.getIdUsuario().toString(),
                    Map.of(
                            "username", savedUser.getUsername(),
                            "estadoPrevio", true,
                            "nuevoEstado", false,
                            "sesionesRevocadas", true
                    ),
                    ipAddress
            );

            return mapToUserResponse(savedUser);
        } else {
            usuario.setEstado(true);
            Usuario savedUser = usuarioRepository.save(usuario);

            auditoriaIdentityService.registrarEvento(
                    operatorId,
                    operatorUsername,
                    "USUARIO_ACTIVADO",
                    "usuario",
                    savedUser.getIdUsuario().toString(),
                    Map.of(
                            "username", savedUser.getUsername(),
                            "estadoPrevio", false,
                            "nuevoEstado", true
                    ),
                    ipAddress
            );

            return mapToUserResponse(savedUser);
        }
    }

    @Override
    @Transactional
    public UserResponse assignRoles(UUID id, AssignRolesRequest request, UserPrincipal currentUser, String ipAddress) {
        Objects.requireNonNull(request, "request no puede ser nulo");

        // Control de escalamiento de privilegios: Solo un ADMINISTRADOR puede asignar o modificar roles (TASK-ID-15-R1 FASE 2)
        boolean isOperatorAdmin = currentUser != null && currentUser.roles() != null &&
                currentUser.roles().contains(ROLE_ADMIN_NAME);
        if (!isOperatorAdmin) {
            throw new BusinessRuleException("Solo un usuario con rol ADMINISTRADOR puede asignar o modificar roles.");
        }

        Usuario usuario = usuarioRepository.findById(id)
                .orElseThrow(() -> new UserNotFoundException("Usuario no encontrado con ID: " + id));

        Set<Rol> targetRoles = new HashSet<>();
        for (String roleName : request.roles()) {
            if (roleName != null && !roleName.isBlank()) {
                String trimmedRole = roleName.trim().toUpperCase(Locale.ROOT);
                Rol rol = rolRepository.findByNombreRol(trimmedRole)
                        .orElseThrow(() -> new RoleNotFoundException("El rol '" + roleName + "' no existe en el catálogo."));
                targetRoles.add(rol);
            }
        }

        // Protección 3: Pérdida del último administrador por remoción de rol bajo concurrencia (TASK-ID-15-R1 FASE 3)
        boolean currentlyAdmin = usuario.getRoles().stream()
                .anyMatch(r -> ROLE_ADMIN_NAME.equalsIgnoreCase(r.getNombreRol()));
        boolean willBeAdmin = targetRoles.stream()
                .anyMatch(r -> ROLE_ADMIN_NAME.equalsIgnoreCase(r.getNombreRol()));

        if (currentlyAdmin && !willBeAdmin && usuario.isEstado()) {
            // Bloqueo pesimista exclusivo (SELECT ... FOR UPDATE en PostgreSQL) para serializar transacciones concurrentes
            rolRepository.findByNombreRolWithLock(ROLE_ADMIN_NAME)
                    .orElseThrow(() -> new RoleNotFoundException("El rol '" + ROLE_ADMIN_NAME + "' no existe en el catálogo."));
            long activeAdmins = usuarioRepository.countActiveAdministrators();
            if (activeAdmins <= 1) {
                throw new BusinessRuleException("No está permitido remover el rol ADMINISTRADOR del único administrador activo del sistema.");
            }
        }

        UUID operatorId = currentUser != null ? currentUser.idUsuario() : null;
        String operatorUsername = currentUser != null ? currentUser.username() : "SYSTEM";

        // Sincronizar roles y registrar diferencias exactas (delta)
        Set<Rol> currentRoles = new HashSet<>(usuario.getRoles());
        Set<String> rolesRevocados = currentRoles.stream()
                .filter(r -> !targetRoles.contains(r))
                .map(Rol::getNombreRol)
                .collect(Collectors.toSet());
        Set<String> rolesAgregados = targetRoles.stream()
                .filter(r -> !currentRoles.contains(r))
                .map(Rol::getNombreRol)
                .collect(Collectors.toSet());

        for (Rol currentRole : currentRoles) {
            if (!targetRoles.contains(currentRole)) {
                usuario.removeRol(currentRole);
            }
        }
        for (Rol targetRole : targetRoles) {
            if (!currentRoles.contains(targetRole)) {
                usuario.addRol(targetRole, operatorId);
            }
        }

        Usuario savedUser = usuarioRepository.save(usuario);

        auditoriaIdentityService.registrarEvento(
                operatorId,
                operatorUsername,
                "ROLES_ASIGNADOS",
                "usuario",
                savedUser.getIdUsuario().toString(),
                Map.of(
                        "username", savedUser.getUsername(),
                        "rolesAsignados", savedUser.getRoles().stream().map(Rol::getNombreRol).collect(Collectors.toSet()),
                        "rolesAgregados", rolesAgregados,
                        "rolesRevocados", rolesRevocados,
                        "asignadoPor", operatorUsername
                ),
                ipAddress
        );

        return mapToUserResponse(savedUser);
    }

    private UserResponse mapToUserResponse(Usuario usuario) {
        Set<String> roleNames = usuario.getRoles().stream()
                .map(Rol::getNombreRol)
                .collect(Collectors.toSet());

        return new UserResponse(
                usuario.getIdUsuario(),
                usuario.getNombres(),
                usuario.getApellidos(),
                usuario.getUsername(),
                usuario.getCorreo(),
                usuario.isEstado(),
                roleNames,
                usuario.getCreadoEn(),
                usuario.getActualizadoEn()
        );
    }
}
