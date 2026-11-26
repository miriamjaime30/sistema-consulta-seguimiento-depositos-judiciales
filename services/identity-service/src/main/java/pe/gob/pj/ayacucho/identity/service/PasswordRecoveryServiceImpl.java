package pe.gob.pj.ayacucho.identity.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import pe.gob.pj.ayacucho.identity.config.PasswordRecoveryProperties;
import pe.gob.pj.ayacucho.identity.domain.PasswordResetToken;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.dto.request.ChangePasswordRequest;
import pe.gob.pj.ayacucho.identity.dto.request.PasswordRecoveryConfirmRequest;
import pe.gob.pj.ayacucho.identity.dto.request.PasswordRecoveryRequest;
import pe.gob.pj.ayacucho.identity.exception.AccountDisabledException;
import pe.gob.pj.ayacucho.identity.exception.DistributedProtectionUnavailableException;
import pe.gob.pj.ayacucho.identity.exception.InvalidCredentialsException;
import pe.gob.pj.ayacucho.identity.exception.InvalidRecoveryTokenException;
import pe.gob.pj.ayacucho.identity.exception.UserNotFoundException;
import pe.gob.pj.ayacucho.identity.repository.PasswordResetTokenRepository;
import pe.gob.pj.ayacucho.identity.repository.RefreshTokenRepository;
import pe.gob.pj.ayacucho.identity.repository.UsuarioRepository;
import pe.gob.pj.ayacucho.identity.security.BruteForceProtectionService;
import pe.gob.pj.ayacucho.identity.security.PasswordRecoveryRateLimitService;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Implementación transaccional de recuperación y cambio de contraseña (RF-04):
 * <ul>
 *   <li>Tokens aleatorios de 32 bytes CSPRNG almacenados únicamente como hash SHA-256.</li>
 *   <li>Expiración acotada (15 min por defecto), invalidación de tokens previos y consumo atómico
 *       de un solo uso mediante {@code SELECT ... FOR UPDATE}.</li>
 *   <li>Revocación inmediata de todos los {@code refresh_token} activos ante cualquier cambio o restablecimiento.</li>
 *   <li>Auditoría transaccional atómica y entrega delegada a {@link PasswordRecoveryDeliveryPort}.</li>
 * </ul>
 */
@Service
public class PasswordRecoveryServiceImpl implements PasswordRecoveryService {

    private static final Logger log = LoggerFactory.getLogger(PasswordRecoveryServiceImpl.class);

    private static final int TOKEN_BYTE_LENGTH = 32;
    private static final int MAX_IP_LENGTH = 45;
    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final int MAX_PASSWORD_LENGTH = 128;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UsuarioRepository usuarioRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordRecoveryProperties properties;
    private final PasswordRecoveryDeliveryPort deliveryPort;
    private final PasswordRecoveryRateLimitService rateLimitService;
    private final BruteForceProtectionService bruteForceProtectionService;
    private final AuditoriaIdentityService auditoriaIdentityService;
    private final TransactionTemplate transactionTemplate;

    public PasswordRecoveryServiceImpl(
            UsuarioRepository usuarioRepository,
            PasswordResetTokenRepository passwordResetTokenRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            PasswordRecoveryProperties properties,
            PasswordRecoveryDeliveryPort deliveryPort,
            PasswordRecoveryRateLimitService rateLimitService,
            BruteForceProtectionService bruteForceProtectionService,
            AuditoriaIdentityService auditoriaIdentityService,
            PlatformTransactionManager transactionManager) {
        this.usuarioRepository = Objects.requireNonNull(usuarioRepository, "usuarioRepository no puede ser nulo");
        this.passwordResetTokenRepository = Objects.requireNonNull(passwordResetTokenRepository, "passwordResetTokenRepository no puede ser nulo");
        this.refreshTokenRepository = Objects.requireNonNull(refreshTokenRepository, "refreshTokenRepository no puede ser nulo");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder no puede ser nulo");
        this.properties = Objects.requireNonNull(properties, "properties no puede ser nulo");
        this.deliveryPort = Objects.requireNonNull(deliveryPort, "deliveryPort no puede ser nulo");
        this.rateLimitService = Objects.requireNonNull(rateLimitService, "rateLimitService no puede ser nulo");
        this.bruteForceProtectionService = Objects.requireNonNull(bruteForceProtectionService, "bruteForceProtectionService no puede ser nulo");
        this.auditoriaIdentityService = Objects.requireNonNull(auditoriaIdentityService, "auditoriaIdentityService no puede ser nulo");
        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager no puede ser nulo"));
    }

    @Override
    public void requestRecovery(PasswordRecoveryRequest request, String clientIp) {
        if (request == null || request.correo() == null || request.correo().trim().isEmpty()) {
            throw new IllegalArgumentException("El correo electrónico es obligatorio.");
        }
        String normalizedEmail = request.correo().trim().toLowerCase(Locale.ROOT);
        String boundedIp = boundIp(clientIp);

        rateLimitService.checkAndRecordRequest(boundedIp, normalizedEmail);

        Optional<Usuario> found = usuarioRepository.findByCorreoIgnoreCase(normalizedEmail);
        if (found.isEmpty() || !found.get().isEstado()) {
            auditoriaIdentityService.registrarEventoIndependiente(
                    null,
                    null,
                    "RECUPERACION_SOLICITADA",
                    "USUARIO",
                    null,
                    Map.of("resultado", "SOLICITUD_PROCESADA"),
                    boundedIp
            );
            return;
        }

        UUID usuarioId = found.get().getIdUsuario();
        String rawToken = generateRawToken();
        String tokenHash = sha256Hex(rawToken);
        Instant expiresAt = Instant.now().plus(properties.getTokenExpirationMinutes(), ChronoUnit.MINUTES);

        transactionTemplate.executeWithoutResult(status -> {
            Usuario user = usuarioRepository.findById(usuarioId)
                    .orElseThrow(() -> new UserNotFoundException("Usuario no encontrado."));
            if (!user.isEstado()) {
                return;
            }
            passwordResetTokenRepository.revokeAllActiveByUsuarioId(usuarioId);
            PasswordResetToken entity = new PasswordResetToken(user, tokenHash, expiresAt, boundedIp);
            passwordResetTokenRepository.save(entity);

            auditoriaIdentityService.registrarEvento(
                    user.getIdUsuario(),
                    user.getUsername(),
                    "RECUPERACION_SOLICITADA",
                    "USUARIO",
                    user.getIdUsuario().toString(),
                    Map.of("resultado", "TOKEN_EMITIDO", "expiraEn", expiresAt.toString()),
                    boundedIp
            );

            deliveryPort.sendPasswordResetToken(user.getIdUsuario(), user.getCorreo(), rawToken, expiresAt);
        });
    }

    @Override
    public void confirmRecovery(PasswordRecoveryConfirmRequest request, String clientIp) {
        if (request == null || request.token() == null || request.token().trim().isEmpty()) {
            throw new IllegalArgumentException("El token de recuperación es obligatorio.");
        }
        validateNewPasswordPolicy(request.newPassword());

        String boundedIp = boundIp(clientIp);
        rateLimitService.checkAndRecordConfirm(boundedIp);

        String tokenHash = sha256Hex(request.token().trim());
        String encodedNewPassword = passwordEncoder.encode(request.newPassword());

        Usuario affectedUser;
        try {
            affectedUser = transactionTemplate.execute(status -> {
                PasswordResetToken resetToken = passwordResetTokenRepository.findByTokenHashWithLock(tokenHash)
                        .orElseThrow(() -> new InvalidRecoveryTokenException(
                                "El token de recuperación es inválido, ya fue utilizado o ha expirado."));

                Instant now = Instant.now();
                if (resetToken.isUsado()
                        || resetToken.isRevocado()
                        || !resetToken.getExpiraEn().isAfter(now)) {
                    throw new InvalidRecoveryTokenException(
                            "El token de recuperación es inválido, ya fue utilizado o ha expirado.");
                }

                Usuario usuario = resetToken.getUsuario();
                if (!usuario.isEstado()) {
                    throw new InvalidRecoveryTokenException(
                            "La cuenta asociada no se encuentra habilitada para restablecer credenciales.");
                }

                usuario.setPasswordHash(encodedNewPassword);
                usuarioRepository.save(usuario);

                resetToken.setUsado(true);
                resetToken.setUsadoEn(now);
                passwordResetTokenRepository.save(resetToken);
                passwordResetTokenRepository.revokeAllActiveByUsuarioId(usuario.getIdUsuario());

                int revokedSessions = refreshTokenRepository.revokeAllActiveTokensByUsuarioId(usuario.getIdUsuario());

                auditoriaIdentityService.registrarEvento(
                        usuario.getIdUsuario(),
                        usuario.getUsername(),
                        "CREDENCIALES_RESTABLECIDAS",
                        "USUARIO",
                        usuario.getIdUsuario().toString(),
                        Map.of("motivo", "RECUPERACION_TOKEN", "sesionesRevocadas", revokedSessions),
                        boundedIp
                );

                return usuario;
            });
        } catch (InvalidRecoveryTokenException ex) {
            auditoriaIdentityService.registrarEventoIndependiente(
                    null,
                    null,
                    "RECUPERACION_RECHAZADA",
                    "RECUPERACION",
                    null,
                    Map.of("resultado", "RECHAZADA"),
                    boundedIp
            );
            throw ex;
        }

        if (affectedUser != null) {
            resetAttemptsPostCommit(affectedUser);
        }
    }

    private void resetAttemptsPostCommit(Usuario affectedUser) {
        try {
            bruteForceProtectionService.resetAttempts(affectedUser.getUsername());
            bruteForceProtectionService.resetAttempts(affectedUser.getCorreo());
        } catch (DistributedProtectionUnavailableException ex) {
            log.warn("Limpieza post-commit de contadores en Redis diferida por indisponibilidad temporal para usuario={}",
                    affectedUser.getIdUsuario());
        }
    }

    @Override
    public void changePassword(UUID authenticatedUserId, ChangePasswordRequest request, String clientIp) {
        if (authenticatedUserId == null) {
            throw new IllegalArgumentException("El identificador de usuario autenticado es obligatorio.");
        }
        if (request == null) {
            throw new IllegalArgumentException("La solicitud de cambio de contraseña es obligatoria.");
        }
        if (request.currentPassword() == null || request.currentPassword().isBlank()) {
            throw new IllegalArgumentException("La contraseña actual es obligatoria.");
        }
        validateNewPasswordPolicy(request.newPassword());
        String boundedIp = boundIp(clientIp);

        Usuario snapshot = usuarioRepository.findById(authenticatedUserId)
                .orElseThrow(() -> new UserNotFoundException("Usuario no encontrado."));
        if (!snapshot.isEstado()) {
            throw new AccountDisabledException("La cuenta de usuario se encuentra deshabilitada.");
        }
        if (!passwordEncoder.matches(request.currentPassword(), snapshot.getPasswordHash())) {
            throw new InvalidCredentialsException("La contraseña actual ingresada es incorrecta.");
        }
        if (request.newPassword().equals(request.currentPassword())
                || passwordEncoder.matches(request.newPassword(), snapshot.getPasswordHash())) {
            throw new IllegalArgumentException("La nueva contraseña debe ser diferente a la contraseña actual.");
        }

        String encodedNewPassword = passwordEncoder.encode(request.newPassword());

        transactionTemplate.executeWithoutResult(status -> {
            Usuario usuario = usuarioRepository.findById(authenticatedUserId)
                    .orElseThrow(() -> new UserNotFoundException("Usuario no encontrado."));
            if (!usuario.isEstado()) {
                throw new AccountDisabledException("La cuenta de usuario se encuentra deshabilitada.");
            }
            usuario.setPasswordHash(encodedNewPassword);
            usuarioRepository.save(usuario);

            int revokedSessions = refreshTokenRepository.revokeAllActiveTokensByUsuarioId(authenticatedUserId);

            auditoriaIdentityService.registrarEvento(
                    usuario.getIdUsuario(),
                    usuario.getUsername(),
                    "CONTRASENA_ACTUALIZADA",
                    "USUARIO",
                    usuario.getIdUsuario().toString(),
                    Map.of("motivo", "CAMBIO_VOLUNTARIO", "sesionesRevocadas", revokedSessions),
                    boundedIp
            );
        });
    }

    private String generateRawToken() {
        byte[] bytes = new byte[TOKEN_BYTE_LENGTH];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo SHA-256 no disponible en la JVM", e);
        }
    }

    private void validateNewPasswordPolicy(String newPassword) {
        if (newPassword == null || newPassword.isBlank()) {
            throw new IllegalArgumentException("La nueva contraseña es obligatoria.");
        }
        if (newPassword.length() < MIN_PASSWORD_LENGTH || newPassword.length() > MAX_PASSWORD_LENGTH) {
            throw new IllegalArgumentException(
                    "La nueva contraseña debe tener entre " + MIN_PASSWORD_LENGTH + " y " + MAX_PASSWORD_LENGTH + " caracteres.");
        }
    }

    private String boundIp(String clientIp) {
        if (clientIp == null) {
            return null;
        }
        String trimmed = clientIp.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > MAX_IP_LENGTH ? trimmed.substring(0, MAX_IP_LENGTH) : trimmed;
    }
}
