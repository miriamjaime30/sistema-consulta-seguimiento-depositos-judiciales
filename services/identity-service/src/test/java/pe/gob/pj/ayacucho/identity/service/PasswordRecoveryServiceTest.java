package pe.gob.pj.ayacucho.identity.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import pe.gob.pj.ayacucho.identity.exception.DistributedProtectionUnavailableException;
import pe.gob.pj.ayacucho.identity.security.PasswordRecoveryRateLimitServiceImpl;

import static org.mockito.Mockito.times;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import pe.gob.pj.ayacucho.identity.config.PasswordRecoveryProperties;
import pe.gob.pj.ayacucho.identity.domain.PasswordResetToken;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.dto.request.ChangePasswordRequest;
import pe.gob.pj.ayacucho.identity.dto.request.PasswordRecoveryConfirmRequest;
import pe.gob.pj.ayacucho.identity.dto.request.PasswordRecoveryRequest;
import pe.gob.pj.ayacucho.identity.exception.AccountDisabledException;
import pe.gob.pj.ayacucho.identity.exception.InvalidCredentialsException;
import pe.gob.pj.ayacucho.identity.exception.InvalidRecoveryTokenException;
import pe.gob.pj.ayacucho.identity.repository.PasswordResetTokenRepository;
import pe.gob.pj.ayacucho.identity.repository.RefreshTokenRepository;
import pe.gob.pj.ayacucho.identity.repository.UsuarioRepository;
import pe.gob.pj.ayacucho.identity.security.BruteForceProtectionService;
import pe.gob.pj.ayacucho.identity.security.PasswordRecoveryRateLimitService;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Pruebas Unitarias: PasswordRecoveryService (RF-04)")
class PasswordRecoveryServiceTest {

    @Mock
    private UsuarioRepository usuarioRepository;
    @Mock
    private PasswordResetTokenRepository passwordResetTokenRepository;
    @Mock
    private RefreshTokenRepository refreshTokenRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private PasswordRecoveryDeliveryPort deliveryPort;
    @Mock
    private PasswordRecoveryRateLimitService rateLimitService;
    @Mock
    private BruteForceProtectionService bruteForceProtectionService;
    @Mock
    private AuditoriaIdentityService auditoriaIdentityService;
    @Mock
    private PlatformTransactionManager transactionManager;

    private PasswordRecoveryProperties properties;
    private PasswordRecoveryServiceImpl service;

    @BeforeEach
    void setUp() {
        properties = new PasswordRecoveryProperties();
        lenient().when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());
        service = new PasswordRecoveryServiceImpl(
                usuarioRepository,
                passwordResetTokenRepository,
                refreshTokenRepository,
                passwordEncoder,
                properties,
                deliveryPort,
                rateLimitService,
                bruteForceProtectionService,
                auditoriaIdentityService,
                transactionManager
        );
    }

    @Test
    @DisplayName("Correo inexistente no revela estado, no invoca entrega y audita RECUPERACION_SOLICITADA")
    void requestForUnknownEmailIsSilentAndAudited() {
        when(usuarioRepository.findByCorreoIgnoreCase("fixture-user-023@example.test")).thenReturn(Optional.empty());

        service.requestRecovery(new PasswordRecoveryRequest("fixture-user-023@example.test"), "10.1.1.5");

        verifyNoInteractions(deliveryPort);
        verify(passwordResetTokenRepository, never()).save(any());
        verify(auditoriaIdentityService).registrarEventoIndependiente(
                isNull(), isNull(), eq("RECUPERACION_SOLICITADA"), eq("USUARIO"), isNull(), any(), eq("10.1.1.5"));
    }

    @Test
    @DisplayName("Usuario activo emite token 32B aleatorio, persiste solo hash SHA-256 y revoca previos")
    void requestForActiveUserHashesTokenAndRevokesPrevious() throws Exception {
        UUID userId = UUID.randomUUID();
        Usuario activeUser = userWithId(userId, "operador.pj", "fixture-user-026@example.test", "$argon2id$old", true);

        when(usuarioRepository.findByCorreoIgnoreCase("fixture-user-026@example.test")).thenReturn(Optional.of(activeUser));
        when(usuarioRepository.findById(userId)).thenReturn(Optional.of(activeUser));

        service.requestRecovery(new PasswordRecoveryRequest("fixture-user-026@example.test"), "10.1.1.8");

        ArgumentCaptor<PasswordResetToken> savedCaptor = ArgumentCaptor.forClass(PasswordResetToken.class);
        ArgumentCaptor<String> rawTokenCaptor = ArgumentCaptor.forClass(String.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> auditDetailsCaptor = ArgumentCaptor.forClass(Map.class);

        verify(passwordResetTokenRepository).revokeAllActiveByUsuarioId(userId);
        verify(passwordResetTokenRepository).save(savedCaptor.capture());
        verify(deliveryPort).sendPasswordResetToken(eq(userId), eq("fixture-user-026@example.test"), rawTokenCaptor.capture(), any());
        verify(auditoriaIdentityService).registrarEvento(
                eq(userId), eq("operador.pj"), eq("RECUPERACION_SOLICITADA"), eq("USUARIO"),
                eq(userId.toString()), auditDetailsCaptor.capture(), eq("10.1.1.8"));

        String rawToken = rawTokenCaptor.getValue();
        PasswordResetToken saved = savedCaptor.getValue();
        assertThat(rawToken).isNotBlank().hasSizeGreaterThanOrEqualTo(40);
        assertThat(saved.getTokenHash()).hasSize(64).isNotEqualTo(rawToken);
        assertThat(saved.getTokenHash()).isEqualTo(PasswordRecoveryServiceImpl.sha256Hex(rawToken));
        assertThat(auditDetailsCaptor.getValue().toString()).doesNotContain(rawToken);
    }

    @Test
    @DisplayName("Confirmación rechaza token expirado, ya usado, revocado o cuenta deshabilitada")
    void confirmRejectsInvalidStates() throws Exception {
        String raw = "token_raw_12345678901234567890";
        String hash = PasswordRecoveryServiceImpl.sha256Hex(raw);
        Usuario active = userWithId(UUID.randomUUID(), "u1", "fixture-user-029@example.test", "$argon2id$h", true);

        when(passwordEncoder.encode("NuevaClave#2026")).thenReturn("$argon2id$new");

        // Expirado
        PasswordResetToken expired = new PasswordResetToken(active, hash, Instant.now().minusSeconds(60), "10.0.0.1");
        when(passwordResetTokenRepository.findByTokenHashWithLock(hash)).thenReturn(Optional.of(expired));
        assertThatThrownBy(() -> service.confirmRecovery(new PasswordRecoveryConfirmRequest(raw, "NuevaClave#2026"), "10.0.0.1"))
                .isInstanceOf(InvalidRecoveryTokenException.class);

        // Ya usado
        PasswordResetToken used = new PasswordResetToken(active, hash, Instant.now().plusSeconds(300), "10.0.0.1");
        used.setUsado(true);
        when(passwordResetTokenRepository.findByTokenHashWithLock(hash)).thenReturn(Optional.of(used));
        assertThatThrownBy(() -> service.confirmRecovery(new PasswordRecoveryConfirmRequest(raw, "NuevaClave#2026"), "10.0.0.1"))
                .isInstanceOf(InvalidRecoveryTokenException.class);

        // Revocado
        PasswordResetToken revoked = new PasswordResetToken(active, hash, Instant.now().plusSeconds(300), "10.0.0.1");
        revoked.setRevocado(true);
        when(passwordResetTokenRepository.findByTokenHashWithLock(hash)).thenReturn(Optional.of(revoked));
        assertThatThrownBy(() -> service.confirmRecovery(new PasswordRecoveryConfirmRequest(raw, "NuevaClave#2026"), "10.0.0.1"))
                .isInstanceOf(InvalidRecoveryTokenException.class);

        // Usuario inactivo
        Usuario disabled = userWithId(UUID.randomUUID(), "u2", "fixture-user-030@example.test", "$argon2id$h", false);
        PasswordResetToken ofDisabled = new PasswordResetToken(disabled, hash, Instant.now().plusSeconds(300), "10.0.0.1");
        when(passwordResetTokenRepository.findByTokenHashWithLock(hash)).thenReturn(Optional.of(ofDisabled));
        assertThatThrownBy(() -> service.confirmRecovery(new PasswordRecoveryConfirmRequest(raw, "NuevaClave#2026"), "10.0.0.1"))
                .isInstanceOf(InvalidRecoveryTokenException.class);
    }

    @Test
    @DisplayName("Cambio de contraseña autenticado valida clave actual, impide reutilizarla, revoca refresh tokens y audita")
    void changePasswordValidatesAndRevokesSessions() throws Exception {
        UUID userId = UUID.randomUUID();
        Usuario active = userWithId(userId, "benef.1", "fixture-user-011@example.test", "$argon2id$curr", true);
        when(usuarioRepository.findById(userId)).thenReturn(Optional.of(active));

        // Clave actual errónea
        when(passwordEncoder.matches("Wrong#1234", "$argon2id$curr")).thenReturn(false);
        assertThatThrownBy(() -> service.changePassword(userId, new ChangePasswordRequest("Wrong#1234", "NewPass#2026!"), "10.2.2.2"))
                .isInstanceOf(InvalidCredentialsException.class);

        // Misma contraseña
        when(passwordEncoder.matches("Curr#2026!", "$argon2id$curr")).thenReturn(true);
        assertThatThrownBy(() -> service.changePassword(userId, new ChangePasswordRequest("Curr#2026!", "Curr#2026!"), "10.2.2.2"))
                .isInstanceOf(IllegalArgumentException.class);

        // Cambio exitoso
        when(passwordEncoder.matches("NewPass#2026!", "$argon2id$curr")).thenReturn(false);
        when(passwordEncoder.encode("NewPass#2026!")).thenReturn("$argon2id$next");
        when(refreshTokenRepository.revokeAllActiveTokensByUsuarioId(userId)).thenReturn(2);

        service.changePassword(userId, new ChangePasswordRequest("Curr#2026!", "NewPass#2026!"), "10.2.2.2");

        assertThat(active.getPasswordHash()).isEqualTo("$argon2id$next");
        verify(refreshTokenRepository).revokeAllActiveTokensByUsuarioId(userId);
        verify(auditoriaIdentityService).registrarEvento(
                eq(userId), eq("benef.1"), eq("CONTRASENA_ACTUALIZADA"), eq("USUARIO"),
                eq(userId.toString()), any(), eq("10.2.2.2"));

        // Cuenta deshabilitada
        active.setEstado(false);
        assertThatThrownBy(() -> service.changePassword(userId, new ChangePasswordRequest("Curr#2026!", "Other#2026!"), "10.2.2.2"))
                .isInstanceOf(AccountDisabledException.class);
    }

    @Test
    @DisplayName("AUD-F5: Capa de servicio valida longitud [8..128] en confirmRecovery y changePassword y audita rechazos")
    void serviceValidatesPasswordBoundsAndAuditsRejectedConfirmations() {
        String raw = "token_raw_12345678901234567890";

        assertThatThrownBy(() -> service.confirmRecovery(
                new PasswordRecoveryConfirmRequest(raw, "Corta1!"), "10.3.3.3"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.confirmRecovery(
                new PasswordRecoveryConfirmRequest(raw, "A".repeat(129)), "10.3.3.3"))
                .isInstanceOf(IllegalArgumentException.class);

        UUID userId = UUID.randomUUID();
        assertThatThrownBy(() -> service.changePassword(
                userId, new ChangePasswordRequest("Curr#2026!", "Corta1!"), "10.3.3.3"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.changePassword(
                userId, new ChangePasswordRequest("Curr#2026!", "B".repeat(129)), "10.3.3.3"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(usuarioRepository, passwordResetTokenRepository);

        when(passwordResetTokenRepository.findByTokenHashWithLock(PasswordRecoveryServiceImpl.sha256Hex(raw)))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.confirmRecovery(
                new PasswordRecoveryConfirmRequest(raw, "ValidaLong#2026"), "10.3.3.4"))
                .isInstanceOf(InvalidRecoveryTokenException.class);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> detailsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditoriaIdentityService, times(1)).registrarEventoIndependiente(
                isNull(), isNull(), eq("RECUPERACION_RECHAZADA"), eq("RECUPERACION"),
                isNull(), detailsCaptor.capture(), eq("10.3.3.4"));
        assertThat(detailsCaptor.getValue().toString())
                .doesNotContain(raw)
                .doesNotContain("ValidaLong#2026");
    }

    @Test
    @DisplayName("Rate limiter de recuperación aplica Fail-Closed ante fallo de Redis")
    @SuppressWarnings("unchecked")
    void rateLimiterFailClosedOnRedisOutage() {
        StringRedisTemplate failingRedis = org.mockito.Mockito.mock(StringRedisTemplate.class);
        when(failingRedis.execute(
                any(org.springframework.data.redis.core.script.RedisScript.class),
                org.mockito.ArgumentMatchers.<java.util.List<String>>any(),
                any(),
                any()))
                .thenThrow(new DataAccessResourceFailureException("Redis connection refused"));
        PasswordRecoveryRateLimitServiceImpl limiter =
                new PasswordRecoveryRateLimitServiceImpl(failingRedis, properties);

        assertThatThrownBy(() -> limiter.checkAndRecordRequest("10.1.1.1", "fixture-user-031@example.test"))
                .isInstanceOf(DistributedProtectionUnavailableException.class);
        assertThatThrownBy(() -> limiter.checkAndRecordConfirm("10.1.1.1"))
                .isInstanceOf(DistributedProtectionUnavailableException.class);
    }

    private Usuario userWithId(UUID id, String username, String email, String hash, boolean active) throws Exception {
        Usuario u = new Usuario("Nombre", "Apellido", username, email, hash);
        u.setEstado(active);
        Field field = Usuario.class.getDeclaredField("idUsuario");
        field.setAccessible(true);
        field.set(u, id);
        return u;
    }
}
