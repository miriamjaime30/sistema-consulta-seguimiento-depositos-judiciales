package pe.gob.pj.ayacucho.identity.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.identity.domain.AuditoriaIdentity;
import pe.gob.pj.ayacucho.identity.domain.PasswordResetToken;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.dto.request.ChangePasswordRequest;
import pe.gob.pj.ayacucho.identity.dto.request.LoginRequest;
import pe.gob.pj.ayacucho.identity.dto.request.PasswordRecoveryConfirmRequest;
import pe.gob.pj.ayacucho.identity.dto.request.PasswordRecoveryRequest;
import pe.gob.pj.ayacucho.identity.dto.response.LoginResponse;
import pe.gob.pj.ayacucho.identity.exception.DistributedProtectionUnavailableException;
import pe.gob.pj.ayacucho.identity.exception.InvalidCredentialsException;
import pe.gob.pj.ayacucho.identity.exception.InvalidRecoveryTokenException;
import pe.gob.pj.ayacucho.identity.exception.TokenCompromisedException;
import pe.gob.pj.ayacucho.identity.security.BruteForceProtectionService;
import org.springframework.jdbc.core.JdbcTemplate;
import pe.gob.pj.ayacucho.identity.repository.AuditoriaIdentityRepository;
import pe.gob.pj.ayacucho.identity.repository.PasswordResetTokenRepository;
import pe.gob.pj.ayacucho.identity.repository.RefreshTokenRepository;
import pe.gob.pj.ayacucho.identity.repository.RolRepository;
import pe.gob.pj.ayacucho.identity.repository.UsuarioRepository;
import pe.gob.pj.ayacucho.identity.security.TokenService;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pruebas de integración PostgreSQL 16 + Redis 7 + MockMvc para recuperación de contraseña
 * y cambio voluntario autenticado (RF-04): hashing SHA-256, un solo uso bajo concurrencia
 * ({@code SELECT ... FOR UPDATE}), expiración, revocación de refresh tokens, rollback
 * transaccional atómico, anti-abuso Redis y auditoría libre de secretos.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("Integración PG16 + Redis 7 + MockMvc: Recuperación y Cambio de Contraseña (RF-04)")
class PasswordRecoveryPostgresRedisIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("identity_recovery_db")
            .withUsername("identity_admin")
            .withPassword("admin_test_pass");

    @Container
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.properties.hibernate.dialect", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @TestConfiguration
    static class TestRecoveryDeliveryConfiguration {
        @Bean
        @Primary
        RecordingDeliveryAdapter testRecoveryDeliveryPort() {
            return new RecordingDeliveryAdapter();
        }
    }

    static class RecordingDeliveryAdapter implements PasswordRecoveryDeliveryPort {
        private final AtomicReference<String> lastRawToken = new AtomicReference<>();

        @Override
        public void sendPasswordResetToken(
                UUID usuarioId,
                String correoDestino,
                String rawResetToken,
                Instant expiresAt) {
            lastRawToken.set(rawResetToken);
        }

        String takeLastToken() {
            return lastRawToken.get();
        }

        void clear() {
            lastRawToken.set(null);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RecordingDeliveryAdapter deliveryAdapter;

    @Autowired
    private PasswordRecoveryService passwordRecoveryService;

    @Autowired
    private AuthenticationService authenticationService;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private UsuarioRepository usuarioRepository;

    @Autowired
    private RolRepository rolRepository;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private AuditoriaIdentityRepository auditoriaRepository;

    @SpyBean
    private AuditoriaIdentityService auditoriaIdentityService;

    @SpyBean
    private BruteForceProtectionService bruteForceProtectionService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanRedisAndAdapter() {
        deliveryAdapter.clear();
        Mockito.reset(auditoriaIdentityService, bruteForceProtectionService);
        var keys = redisTemplate.keys("auth:*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    @Test
    @DisplayName("Flujo completo RF-04: solicitud, invalidación de previo, confirmación, revocación de refresh y rechazo de reúso")
    void fullRecoveryLifecycleWithHashRevocationAndAudit() throws Exception {
        Usuario user = createUser("rec.user." + shortId(), "rec." + shortId() + "@pj.gob.pe", "InitPass#2026!", "BENEFICIARIO");
        LoginResponse initialLogin = authenticationService.login(
                new LoginRequest(user.getUsername(), "InitPass#2026!"), "10.10.1.1", "JUnit");

        // 1. Primera solicitud vía HTTP -> 202 neutral, sin filtrar token en body
        mockMvc.perform(post("/api/v1/auth/password-recovery/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PasswordRecoveryRequest(user.getCorreo()))))
                .andExpect(status().isAccepted())
                .andExpect(content().string(not(containsString(user.getCorreo()))));

        String firstRawToken = deliveryAdapter.takeLastToken();
        assertThat(firstRawToken).isNotBlank();
        String firstHash = PasswordRecoveryServiceImpl.sha256Hex(firstRawToken);
        PasswordResetToken persistedFirst = passwordResetTokenRepository.findByTokenHash(firstHash).orElseThrow();
        assertThat(persistedFirst.getTokenHash()).isEqualTo(firstHash).isNotEqualTo(firstRawToken);
        assertThat(persistedFirst.isUsado()).isFalse();
        assertThat(persistedFirst.isRevocado()).isFalse();

        // 2. Segunda solicitud invalida el token previo
        mockMvc.perform(post("/api/v1/auth/password-recovery/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PasswordRecoveryRequest(user.getCorreo()))))
                .andExpect(status().isAccepted());

        String secondRawToken = deliveryAdapter.takeLastToken();
        assertThat(secondRawToken).isNotBlank().isNotEqualTo(firstRawToken);
        assertThat(passwordResetTokenRepository.findByTokenHash(firstHash).orElseThrow().isRevocado()).isTrue();

        // Primer token revocado falla
        mockMvc.perform(post("/api/v1/auth/password-recovery/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new PasswordRecoveryConfirmRequest(firstRawToken, "NextPass#2026!"))))
                .andExpect(status().isBadRequest());

        // 3. Confirmación con segundo token -> 204, cambia password y revoca refresh token previo
        mockMvc.perform(post("/api/v1/auth/password-recovery/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new PasswordRecoveryConfirmRequest(secondRawToken, "NextPass#2026!"))))
                .andExpect(status().isNoContent());

        // Reúso rechazado
        mockMvc.perform(post("/api/v1/auth/password-recovery/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new PasswordRecoveryConfirmRequest(secondRawToken, "ThirdPass#2026!"))))
                .andExpect(status().isBadRequest());

        // Refresh token emitido antes de recuperar queda revocado
        assertThat(refreshTokenRepository.findByUsuario_IdUsuario(user.getIdUsuario()))
                .allSatisfy(rt -> assertThat(rt.isRevocado()).isTrue());
        assertThatThrownBy(() -> tokenService.rotateTokens(initialLogin.refreshToken(), "10.10.1.2", "JUnit"))
                .isInstanceOf(TokenCompromisedException.class);

        // Contraseña vieja falla y nueva autentica correctamente
        assertThatThrownBy(() -> authenticationService.login(
                new LoginRequest(user.getUsername(), "InitPass#2026!"), "10.10.1.3", "JUnit"))
                .isInstanceOf(InvalidCredentialsException.class);
        LoginResponse newLogin = authenticationService.login(
                new LoginRequest(user.getUsername(), "NextPass#2026!"), "10.10.1.3", "JUnit");
        assertThat(newLogin.accessToken()).isNotBlank();

        // Auditoría persistida sin secretos
        List<AuditoriaIdentity> audits = auditoriaRepository.findAll().stream()
                .filter(a -> user.getIdUsuario().equals(a.getIdUsuarioOperacion()))
                .toList();
        assertThat(audits).extracting(AuditoriaIdentity::getOperacion)
                .contains("RECUPERACION_SOLICITADA", "CREDENCIALES_RESTABLECIDAS");
        for (AuditoriaIdentity a : audits) {
            if (a.getDetalles() != null) {
                assertThat(a.getDetalles())
                        .doesNotContain(firstRawToken)
                        .doesNotContain(secondRawToken)
                        .doesNotContain("InitPass#2026!")
                        .doesNotContain("NextPass#2026!");
            }
        }
    }

    @Test
    @DisplayName("Concurrencia real PG16: dos hilos usando el mismo token compiten en SELECT FOR UPDATE y solo uno triunfa")
    void concurrentConfirmWithSameTokenAllowsExactlyOneWinner() throws Exception {
        Usuario user = createUser("race.user." + shortId(), "race." + shortId() + "@pj.gob.pe", "RacePass#2026!", "BENEFICIARIO");
        passwordRecoveryService.requestRecovery(new PasswordRecoveryRequest(user.getCorreo()), "10.20.1.1");
        String rawToken = deliveryAdapter.takeLastToken();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger rejections = new AtomicInteger();

        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                final String candidatePass = "RaceWinner#" + i + "2026";
                tasks.add(() -> {
                    ready.countDown();
                    go.await(5, TimeUnit.SECONDS);
                    try {
                        passwordRecoveryService.confirmRecovery(
                                new PasswordRecoveryConfirmRequest(rawToken, candidatePass), "10.20.1.9");
                        successes.incrementAndGet();
                    } catch (InvalidRecoveryTokenException ex) {
                        rejections.incrementAndGet();
                    }
                    return null;
                });
            }
            List<Future<Void>> futures = tasks.stream().map(pool::submit).toList();
            ready.await(5, TimeUnit.SECONDS);
            go.countDown();
            for (Future<Void> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(successes.get()).isEqualTo(1);
        assertThat(rejections.get()).isEqualTo(1);
        PasswordResetToken token = passwordResetTokenRepository
                .findByTokenHash(PasswordRecoveryServiceImpl.sha256Hex(rawToken)).orElseThrow();
        assertThat(token.isUsado()).isTrue();
    }

    @Test
    @DisplayName("Atomicidad ante fallo de auditoría: rollback total de contraseña, token usado y sesiones")
    void auditFailureRollsBackConfirmRecovery() {
        Usuario user = createUser("rb.user." + shortId(), "rb." + shortId() + "@pj.gob.pe", "OrigPass#2026!", "BENEFICIARIO");
        LoginResponse session = authenticationService.login(
                new LoginRequest(user.getUsername(), "OrigPass#2026!"), "10.30.1.1", "JUnit");

        passwordRecoveryService.requestRecovery(new PasswordRecoveryRequest(user.getCorreo()), "10.30.1.1");
        String rawToken = deliveryAdapter.takeLastToken();
        String originalHash = usuarioRepository.findById(user.getIdUsuario()).orElseThrow().getPasswordHash();

        doThrow(new IllegalStateException("Fallo simulado de auditoría PG16"))
                .when(auditoriaIdentityService)
                .registrarEvento(eq(user.getIdUsuario()), any(), eq("CREDENCIALES_RESTABLECIDAS"), any(), any(), any(), any());

        assertThatThrownBy(() -> passwordRecoveryService.confirmRecovery(
                new PasswordRecoveryConfirmRequest(rawToken, "RollbackPass#2026!"), "10.30.1.2"))
                .isInstanceOf(IllegalStateException.class);

        Mockito.reset(auditoriaIdentityService);

        Usuario reloaded = usuarioRepository.findById(user.getIdUsuario()).orElseThrow();
        PasswordResetToken reloadedToken = passwordResetTokenRepository
                .findByTokenHash(PasswordRecoveryServiceImpl.sha256Hex(rawToken)).orElseThrow();

        assertThat(reloaded.getPasswordHash()).isEqualTo(originalHash);
        assertThat(reloadedToken.isUsado()).isFalse();
        assertThat(refreshTokenRepository.findByUsuario_IdUsuario(user.getIdUsuario()))
                .anySatisfy(rt -> assertThat(rt.isRevocado()).isFalse());
    }

    @Test
    @DisplayName("AUD-F2: Indisponibilidad de Redis solo en resetAttempts post-commit no devuelve 503 ni revierte confirmación")
    void redisFailureOnPostCommitResetAttemptsStillReturns204() throws Exception {
        Usuario user = createUser("f2.user." + shortId(), "f2." + shortId() + "@pj.gob.pe", "OrigF2#2026!", "BENEFICIARIO");
        authenticationService.login(new LoginRequest(user.getUsername(), "OrigF2#2026!"), "10.31.1.1", "JUnit");
        passwordRecoveryService.requestRecovery(new PasswordRecoveryRequest(user.getCorreo()), "10.31.1.1");
        String rawToken = deliveryAdapter.takeLastToken();

        doThrow(new DistributedProtectionUnavailableException("Redis caído post-commit"))
                .when(bruteForceProtectionService).resetAttempts(any());

        try {
            mockMvc.perform(post("/api/v1/auth/password-recovery/confirm")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    new PasswordRecoveryConfirmRequest(rawToken, "NewF2#2026!"))))
                    .andExpect(status().isNoContent());
        } finally {
            Mockito.reset(bruteForceProtectionService);
        }

        Usuario updated = usuarioRepository.findById(user.getIdUsuario()).orElseThrow();
        assertThat(passwordEncoder.matches("NewF2#2026!", updated.getPasswordHash())).isTrue();
        assertThat(passwordResetTokenRepository.findByTokenHash(PasswordRecoveryServiceImpl.sha256Hex(rawToken))
                .orElseThrow().isUsado()).isTrue();
        assertThat(refreshTokenRepository.findByUsuario_IdUsuario(user.getIdUsuario()))
                .allSatisfy(rt -> assertThat(rt.isRevocado()).isTrue());
    }

    @Test
    @DisplayName("Rate limiting distribuido en Redis rechaza abuso con HTTP 429")
    void redisRateLimitReturns429OnExcessiveRequests() throws Exception {
        String targetEmail = "ratelimit." + shortId() + "@pj.gob.pe";
        String body = objectMapper.writeValueAsString(new PasswordRecoveryRequest(targetEmail));

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/v1/auth/password-recovery/request")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isAccepted());
        }

        mockMvc.perform(post("/api/v1/auth/password-recovery/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    @DisplayName("Cambio de contraseña autenticado de BENEFICIARIO actualiza clave, revoca sesiones y audita CONTRASENA_ACTUALIZADA")
    void authenticatedBeneficiaryChangePasswordSucceeds() throws Exception {
        Usuario beneficiary = createUser("ben.chg." + shortId(), "ben." + shortId() + "@pj.gob.pe", "BenCurr#2026!", "BENEFICIARIO");
        LoginResponse login = authenticationService.login(
                new LoginRequest(beneficiary.getUsername(), "BenCurr#2026!"), "10.40.1.1", "JUnit");

        // Clave actual incorrecta -> 401
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header("Authorization", "Bearer " + login.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ChangePasswordRequest("Equivocada#2026!", "BenNext#2026!"))))
                .andExpect(status().isUnauthorized());

        // Cambio válido -> 204
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header("Authorization", "Bearer " + login.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ChangePasswordRequest("BenCurr#2026!", "BenNext#2026!"))))
                .andExpect(status().isNoContent());

        // Refresh token revocado
        assertThat(refreshTokenRepository.findByUsuario_IdUsuario(beneficiary.getIdUsuario()))
                .allSatisfy(rt -> assertThat(rt.isRevocado()).isTrue());
        assertThatThrownBy(() -> tokenService.rotateTokens(login.refreshToken(), "10.40.1.2", "JUnit"))
                .isInstanceOf(TokenCompromisedException.class);

        // Token de recuperación expirado en PG16 debe rechazarse con HTTP 400
        passwordRecoveryService.requestRecovery(new PasswordRecoveryRequest(beneficiary.getCorreo()), "10.40.1.3");
        String expiredRaw = deliveryAdapter.takeLastToken();
        jdbcTemplate.update(
                "UPDATE password_reset_token SET expira_en = CURRENT_TIMESTAMP - INTERVAL '1 minute' WHERE token_hash = ?",
                PasswordRecoveryServiceImpl.sha256Hex(expiredRaw));
        mockMvc.perform(post("/api/v1/auth/password-recovery/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new PasswordRecoveryConfirmRequest(expiredRaw, "ExpiredFail#2026!"))))
                .andExpect(status().isBadRequest());

        // AUD-F5: El intento rechazado quedó auditado de forma independiente sin exponer token, usuario ni contraseña
        List<AuditoriaIdentity> rejectedAudits = auditoriaRepository.findAll().stream()
                .filter(a -> "RECUPERACION_RECHAZADA".equals(a.getOperacion()))
                .toList();
        assertThat(rejectedAudits).isNotEmpty();
        assertThat(rejectedAudits).allSatisfy(a -> {
            assertThat(a.getIdUsuarioOperacion()).isNull();
            assertThat(a.getDetalles()).doesNotContain(expiredRaw).doesNotContain("ExpiredFail#2026!");
        });

        // Login con nueva contraseña
        LoginResponse afterChange = authenticationService.login(
                new LoginRequest(beneficiary.getUsername(), "BenNext#2026!"), "10.40.1.2", "JUnit");
        assertThat(afterChange.accessToken()).isNotBlank();

        List<AuditoriaIdentity> audits = auditoriaRepository.findAll().stream()
                .filter(a -> beneficiary.getIdUsuario().equals(a.getIdUsuarioOperacion()))
                .toList();
        assertThat(audits).extracting(AuditoriaIdentity::getOperacion)
                .contains("CONTRASENA_ACTUALIZADA");
    }

    private Usuario createUser(String username, String correo, String rawPassword, String roleName) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            Rol role = rolRepository.findByNombreRol(roleName).orElseThrow();
            Usuario usuario = new Usuario(
                    "Recovery",
                    "Test",
                    username,
                    correo,
                    passwordEncoder.encode(rawPassword)
            );
            usuario.addRol(role);
            return usuarioRepository.saveAndFlush(usuario);
        });
    }

    private String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
