package pe.gob.pj.ayacucho.identity.service;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.dto.request.LoginRequest;
import pe.gob.pj.ayacucho.identity.dto.request.LogoutRequest;
import pe.gob.pj.ayacucho.identity.dto.request.RefreshTokenRequest;
import pe.gob.pj.ayacucho.identity.dto.response.LoginResponse;
import pe.gob.pj.ayacucho.identity.dto.response.TokenResponse;
import pe.gob.pj.ayacucho.identity.exception.AccountDisabledException;
import pe.gob.pj.ayacucho.identity.exception.AccountLockedException;
import pe.gob.pj.ayacucho.identity.exception.InvalidCredentialsException;
import pe.gob.pj.ayacucho.identity.repository.UsuarioRepository;
import pe.gob.pj.ayacucho.identity.security.BruteForceProtectionService;
import pe.gob.pj.ayacucho.identity.security.TokenService;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Implementación del servicio de autenticación integrada con protección distribuida contra
 * fuerza bruta respaldada por Redis y política estricta Fail-Closed (TASK-ID-11, RF-01, OBS-04).
 * <p>
 * Decisiones arquitectónicas y de seguridad aplicadas:
 * <ul>
 *   <li>Sin {@code @Transactional} global en {@link #login}: evita retener conexiones JDBC del pool
 *       HikariCP durante operaciones de red hacia Redis y el cálculo intensivo de Argon2id.</li>
 *   <li>Convergencia canónica: {@code username} y {@code correo} de una misma cuenta existente
 *       convergen al {@code username} normalizado con {@code trim().toLowerCase(Locale.ROOT)}.</li>
 *   <li>Mitigación contra enumeración temporal y semántica: ante usuarios inexistentes se verifica
 *       la contraseña contra un {@code dummyPasswordHash} Argon2id precalculado una única vez al
 *       inicializar el servicio con el mismo {@link PasswordEncoder} productivo, registrando el
 *       intento sobre el identificador normalizado con mensajes idénticos.</li>
 *   <li>Comprobación y reinicio atómicos en Redis ({@code H-ID11-01}): sustituye la consulta y el
 *       borrado separados por {@link BruteForceProtectionService#checkNotBlockedAndResetAttempts(String)},
 *       eliminando la condición de carrera dentro de Redis entre ambas operaciones, aunque sin constituir
 *       atomicidad transaccional distribuida extremo a extremo entre Redis y PostgreSQL.</li>
 *   <li>Validación defensiva de atributos obligatorios ({@code H-ID11-06}): verifica que {@code username}
 *       y {@code correo} no sean nulos ni estén en blanco antes de emitir tokens.</li>
 *   <li>Independencia de sesiones activas: {@link #refresh} y {@link #logout} operan exclusivamente
 *       sobre PostgreSQL a través de {@link TokenService}, sin tocar Redis.</li>
 *   <li>Observaciones reservadas para etapas posteriores: el acceso previo a PostgreSQL cuando se usa el
 *       {@code correo} de una cuenta bloqueada ({@code H-ID11-02}) se evaluará junto con la estrategia
 *       de rate limiting perimetral; la unicidad normalizada e índices funcionales {@code LOWER(...)}
 *       ({@code H-ID11-04}) corresponden a {@code TASK-ID-15}.</li>
 * </ul>
 */
@Service
public class AuthenticationServiceImpl implements AuthenticationService {

    private static final int MAX_IDENTIFIER_LENGTH = 150;
    private static final int MAX_PASSWORD_LENGTH = 128;
    private static final int MAX_REFRESH_TOKEN_LENGTH = 128;

    private static final String DUMMY_PASSWORD_SEED =
            "pj-ayacucho-identity-dummy-argon2id-mitigation-seed-2026!";

    public static final String INVALID_CREDENTIALS_MESSAGE =
            "Nombre de usuario o contraseña incorrectos.";
    public static final String ACCOUNT_LOCKED_MESSAGE =
            "La cuenta se encuentra bloqueada temporalmente por múltiples intentos fallidos.";
    public static final String ACCOUNT_DISABLED_MESSAGE =
            "La cuenta de usuario se encuentra inactiva.";

    private final UsuarioRepository usuarioRepository;
    private final PasswordEncoder passwordEncoder;
    private final BruteForceProtectionService bruteForceProtectionService;
    private final TokenService tokenService;
    private final String dummyPasswordHash;

    public AuthenticationServiceImpl(
            UsuarioRepository usuarioRepository,
            PasswordEncoder passwordEncoder,
            BruteForceProtectionService bruteForceProtectionService,
            TokenService tokenService) {
        this.usuarioRepository = Objects.requireNonNull(usuarioRepository, "usuarioRepository no puede ser nulo");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder no puede ser nulo");
        this.bruteForceProtectionService = Objects.requireNonNull(
                bruteForceProtectionService, "bruteForceProtectionService no puede ser nulo");
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService no puede ser nulo");

        String precalculatedHash = this.passwordEncoder.encode(DUMMY_PASSWORD_SEED);
        if (precalculatedHash == null || precalculatedHash.isBlank()) {
            throw new IllegalStateException(
                    "No fue posible inicializar el hash Argon2id de mitigación contra enumeración");
        }
        this.dummyPasswordHash = precalculatedHash;
    }

    @Override
    public LoginResponse login(LoginRequest request, String ipAddress, String userAgent) {
        // Paso 1: Validación defensiva y normalización del identificador antes de consultar Redis
        validateLoginRequest(request);
        String normalizedInput = request.username().trim().toLowerCase(Locale.ROOT);

        // Paso 2: Comprobación inicial de bloqueo (corta antes de PostgreSQL y antes de Argon2id)
        if (bruteForceProtectionService.isBlocked(normalizedInput)) {
            throw new AccountLockedException(ACCOUNT_LOCKED_MESSAGE);
        }

        // Paso 3: Búsqueda insensible a mayúsculas con carga anticipada de roles y permisos (sin N+1)
        Optional<Usuario> optUsuario =
                usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions(normalizedInput);

        // Paso 5: Usuario inexistente (dummy hash Argon2id precalculado + registro sobre clave normalizada)
        if (optUsuario.isEmpty()) {
            passwordEncoder.matches(request.password(), this.dummyPasswordHash);
            boolean locked = bruteForceProtectionService.recordFailedAttempt(normalizedInput);
            if (locked) {
                throw new AccountLockedException(ACCOUNT_LOCKED_MESSAGE);
            }
            throw new InvalidCredentialsException(INVALID_CREDENTIALS_MESSAGE);
        }

        // Paso 4: Usuario existente (convergencia al username canónico en minúsculas)
        Usuario usuario = optUsuario.get();
        if (usuario.getUsername() == null || usuario.getUsername().isBlank()) {
            throw new IllegalStateException("Inconsistencia interna en los atributos obligatorios del usuario");
        }
        String canonicalId = usuario.getUsername().trim().toLowerCase(Locale.ROOT);

        if (!canonicalId.equals(normalizedInput) && bruteForceProtectionService.isBlocked(canonicalId)) {
            // H-ID11-02: Propagar bloqueo al alias de correo para que futuras peticiones corten en Paso 2
            bruteForceProtectionService.block(normalizedInput);
            throw new AccountLockedException(ACCOUNT_LOCKED_MESSAGE);
        }

        boolean passwordMatches = passwordEncoder.matches(request.password(), usuario.getPasswordHash());
        if (!passwordMatches) {
            boolean locked = bruteForceProtectionService.recordFailedAttempt(canonicalId);
            if (locked) {
                // H-ID11-02: Si se alcanza el umbral de bloqueo, propagar el bloqueo al correo
                if (usuario.getCorreo() != null && !usuario.getCorreo().isBlank()) {
                    String canonicalEmail = usuario.getCorreo().trim().toLowerCase(Locale.ROOT);
                    if (!canonicalEmail.equals(canonicalId)) {
                        bruteForceProtectionService.block(canonicalEmail);
                    }
                }
                throw new AccountLockedException(ACCOUNT_LOCKED_MESSAGE);
            }
            throw new InvalidCredentialsException(INVALID_CREDENTIALS_MESSAGE);
        }

        // Paso 6: Cuenta inactiva (evaluada exclusivamente tras verificar la contraseña correcta)
        if (!usuario.isEstado()) {
            throw new AccountDisabledException(ACCOUNT_DISABLED_MESSAGE);
        }

        // Validación defensiva de atributos requeridos para emisión de tokens (H-ID11-06)
        validateUserAttributesForTokenIssuance(usuario);

        // Paso 7/8 unificado (H-ID11-01): comprobación de bloqueo y reinicio de intentos atómicos en Redis.
        // Límite de la garantía: el script Lua garantiza atomicidad únicamente entre la verificación de
        // 'auth:blocked:{id}' y la eliminación de 'auth:attempts:{id}' dentro de Redis. No hace atómico
        // el flujo completo entre Redis y PostgreSQL: subsiste una ventana residual entre la finalización
        // de esta operación Lua y la persistencia del refresh token en PostgreSQL.
        if (!bruteForceProtectionService.checkNotBlockedAndResetAttempts(canonicalId)) {
            throw new AccountLockedException(ACCOUNT_LOCKED_MESSAGE);
        }

        // Paso 9: Emisión de tokens delegada íntegramente en TokenService
        TokenResponse tokenResponse = tokenService.generateTokens(usuario, ipAddress, userAgent);
        return buildLoginResponse(usuario, tokenResponse);
    }

    @Override
    public TokenResponse refresh(RefreshTokenRequest request, String ipAddress, String userAgent) {
        validateRefreshTokenValue(request != null ? request.refreshToken() : null);
        return tokenService.rotateTokens(request.refreshToken(), ipAddress, userAgent);
    }

    @Override
    public void logout(LogoutRequest request) {
        validateRefreshTokenValue(request != null ? request.refreshToken() : null);
        tokenService.revokeToken(request.refreshToken());
    }

    private void validateLoginRequest(LoginRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("La solicitud de autenticación no puede ser nula");
        }
        if (request.username() == null || request.username().trim().isEmpty()
                || request.username().length() > MAX_IDENTIFIER_LENGTH) {
            throw new IllegalArgumentException("El identificador de autenticación es inválido");
        }
        if (request.password() == null || request.password().isBlank()
                || request.password().length() > MAX_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("Las credenciales de autenticación tienen un formato inválido");
        }
    }

    private void validateRefreshTokenValue(String refreshToken) {
        if (refreshToken == null || refreshToken.trim().isEmpty()
                || refreshToken.length() > MAX_REFRESH_TOKEN_LENGTH) {
            throw new IllegalArgumentException("El token de refresco proporcionado es inválido");
        }
    }

    private void validateUserAttributesForTokenIssuance(Usuario usuario) {
        if (usuario.getUsername() == null || usuario.getUsername().isBlank()
                || usuario.getCorreo() == null || usuario.getCorreo().isBlank()) {
            throw new IllegalStateException("Inconsistencia interna en los atributos obligatorios del usuario");
        }
    }

    private LoginResponse buildLoginResponse(Usuario usuario, TokenResponse tokenResponse) {
        List<String> roles = usuario.getRoles() != null
                ? usuario.getRoles().stream()
                        .filter(Objects::nonNull)
                        .map(Rol::getNombreRol)
                        .filter(Objects::nonNull)
                        .sorted()
                        .toList()
                : List.of();

        LoginResponse.UserSummary userSummary = new LoginResponse.UserSummary(
                usuario.getIdUsuario(),
                usuario.getUsername(),
                usuario.getNombres(),
                usuario.getApellidos(),
                usuario.getCorreo(),
                roles
        );

        return new LoginResponse(
                tokenResponse.accessToken(),
                tokenResponse.tokenType(),
                tokenResponse.expiresIn(),
                tokenResponse.refreshToken(),
                userSummary
        );
    }
}
