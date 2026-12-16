package pe.gob.pj.ayacucho.identity.bootstrap;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.dto.user.CreateUserRequest;
import pe.gob.pj.ayacucho.identity.repository.RolRepository;
import pe.gob.pj.ayacucho.identity.repository.UsuarioRepository;
import pe.gob.pj.ayacucho.identity.service.AuditoriaIdentityService;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Crea el primer usuario ADMINISTRADOR de una instalación nueva, en una sola transacción.
 * <ul>
 *   <li>Valida con las mismas restricciones de {@link CreateUserRequest} que la creación de usuarios por API y
 *       normaliza username y correo igual que {@code UserServiceImpl.createUser}.</li>
 *   <li>Cifra la contraseña con el {@link PasswordEncoder} de la aplicación (Argon2id).</li>
 *   <li>Bloquea la fila del rol ADMINISTRADOR ({@code SELECT ... FOR UPDATE}) antes de comprobar que no exista un
 *       administrador activo, de modo que dos ejecuciones concurrentes no puedan crear dos administradores.</li>
 *   <li>Registra la auditoría {@code USUARIO_CREADO} con la identidad de operación {@value #OPERATION_IDENTITY} y
 *       sin usuario operador (no existe ningún usuario previo que pueda representarla).</li>
 * </ul>
 * Solo existe con el perfil {@code bootstrap-admin}; no se expone por HTTP.
 */
@Service
@Profile(BootstrapAdminService.PROFILE)
public class BootstrapAdminService {

    public static final String PROFILE = "bootstrap-admin";
    public static final String OPERATION_IDENTITY = "BOOTSTRAP";
    static final String ADMIN_ROLE = "ADMINISTRADOR";
    static final String AUDIT_OPERATION = "USUARIO_CREADO";

    private final UsuarioRepository usuarioRepository;
    private final RolRepository rolRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditoriaIdentityService auditoriaIdentityService;
    private final Validator validator;

    public BootstrapAdminService(
            UsuarioRepository usuarioRepository,
            RolRepository rolRepository,
            PasswordEncoder passwordEncoder,
            AuditoriaIdentityService auditoriaIdentityService,
            Validator validator) {
        this.usuarioRepository = Objects.requireNonNull(usuarioRepository);
        this.rolRepository = Objects.requireNonNull(rolRepository);
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder);
        this.auditoriaIdentityService = Objects.requireNonNull(auditoriaIdentityService);
        this.validator = Objects.requireNonNull(validator);
    }

    /** Resultado sin datos sensibles. */
    public record Result(UUID idUsuario, String username) {
    }

    @Transactional
    public Result createFirstAdministrator(String nombres, String apellidos, String username, String correo,
                                           String rawPassword) {
        CreateUserRequest request = new CreateUserRequest(nombres, apellidos, username, correo, rawPassword,
                Set.of(ADMIN_ROLE));
        validate(request);

        // Normalización idéntica a UserServiceImpl.createUser
        String rawUsername = request.username().trim();
        if (rawUsername.contains("@")) {
            throw invalid("El nombre de usuario no puede contener el carácter '@'");
        }
        String normalizedUsername = rawUsername.toLowerCase(Locale.ROOT);
        String normalizedEmail = request.correo().trim().toLowerCase(Locale.ROOT);

        Rol adminRole = rolRepository.findByNombreRolWithLock(ADMIN_ROLE)
                .orElseThrow(() -> new BootstrapAdminException(BootstrapAdminException.Reason.ROLE_CATALOG_MISSING,
                        "El rol ADMINISTRADOR no existe en el catálogo; verifique que las migraciones se aplicaron."));

        if (usuarioRepository.countActiveAdministrators() > 0) {
            throw new BootstrapAdminException(BootstrapAdminException.Reason.ADMIN_ALREADY_EXISTS,
                    "Ya existe un administrador activo; el bootstrap solo puede ejecutarse en una instalación sin administradores.");
        }
        // Los mensajes de conflicto no incluyen el usuario ni el correo: se registran en los logs del comando.
        if (usuarioRepository.existsByUsernameIgnoreCase(normalizedUsername)) {
            throw new BootstrapAdminException(BootstrapAdminException.Reason.USER_CONFLICT,
                    "El nombre de usuario indicado ya se encuentra registrado.");
        }
        if (usuarioRepository.existsByCorreoIgnoreCase(normalizedEmail)) {
            throw new BootstrapAdminException(BootstrapAdminException.Reason.USER_CONFLICT,
                    "El correo electrónico indicado ya se encuentra registrado.");
        }

        Usuario usuario = new Usuario(
                request.nombres().trim(),
                request.apellidos().trim(),
                normalizedUsername,
                normalizedEmail,
                passwordEncoder.encode(request.password())
        );
        usuario.addRol(adminRole, null);
        Usuario saved = usuarioRepository.save(usuario);

        Map<String, Object> detalles = new LinkedHashMap<>();
        detalles.put("username", saved.getUsername());
        detalles.put("correo", saved.getCorreo());
        detalles.put("nombres", saved.getNombres());
        detalles.put("apellidos", saved.getApellidos());
        detalles.put("roles", Set.of(ADMIN_ROLE));
        detalles.put("mecanismo", "bootstrap-admin");

        auditoriaIdentityService.registrarEvento(
                null,
                OPERATION_IDENTITY,
                AUDIT_OPERATION,
                "usuario",
                saved.getIdUsuario().toString(),
                detalles,
                null
        );

        return new Result(saved.getIdUsuario(), saved.getUsername());
    }

    private void validate(CreateUserRequest request) {
        Set<ConstraintViolation<CreateUserRequest>> violations = validator.validate(request);
        if (!violations.isEmpty()) {
            // Solo campo y mensaje de la restricción: nunca el valor rechazado (podría ser la contraseña).
            String detail = violations.stream()
                    .sorted(Comparator.comparing(v -> v.getPropertyPath().toString()))
                    .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                    .collect(Collectors.joining("; "));
            throw invalid("Datos del administrador inválidos: " + detail);
        }
    }

    private static BootstrapAdminException invalid(String message) {
        return new BootstrapAdminException(BootstrapAdminException.Reason.INVALID_INPUT, message);
    }
}
