package pe.gob.pj.ayacucho.identity.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.identity.domain.AuditoriaIdentity;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.dto.request.LoginRequest;
import pe.gob.pj.ayacucho.identity.dto.request.RefreshTokenRequest;
import pe.gob.pj.ayacucho.identity.dto.response.LoginResponse;
import pe.gob.pj.ayacucho.identity.dto.response.TokenResponse;
import pe.gob.pj.ayacucho.identity.exception.AccountDisabledException;
import pe.gob.pj.ayacucho.identity.exception.AccountLockedException;
import pe.gob.pj.ayacucho.identity.exception.InvalidCredentialsException;
import pe.gob.pj.ayacucho.identity.exception.TokenCompromisedException;
import pe.gob.pj.ayacucho.identity.repository.AuditoriaIdentityRepository;
import pe.gob.pj.ayacucho.identity.repository.RefreshTokenRepository;
import pe.gob.pj.ayacucho.identity.repository.RolRepository;
import pe.gob.pj.ayacucho.identity.repository.UsuarioRepository;
import pe.gob.pj.ayacucho.identity.security.TokenService;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pruebas de integración PostgreSQL 16 + Redis 7 para la auditoría completa del ciclo
 * de autenticación (RF-38) y persistencia transaccional independiente {@code REQUIRES_NEW}.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("Integración PG16 + Redis 7: Auditoría de Autenticación y REQUIRES_NEW (RF-38)")
class AuthenticationAuditPostgresRedisIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("identity_auth_audit_db")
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

    @Autowired
    private AuthenticationService authenticationService;

    @Autowired
    private TokenService tokenService;

    @SpyBean
    private AuditoriaIdentityService auditoriaIdentityService;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private AuditoriaIdentityRepository auditoriaRepository;

    @Autowired
    private UsuarioRepository usuarioRepository;

    @Autowired
    private RolRepository rolRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private StringRedisTemplate redisTemplate;

    private Usuario activeUser;
    private Usuario inactiveUser;

    @BeforeEach
    void setUp() {
        Mockito.reset(auditoriaIdentityService);
        if (redisTemplate.getConnectionFactory() != null) {
            try (var conn = redisTemplate.getConnectionFactory().getConnection()) {
                conn.serverCommands().flushDb();
            }
        }

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        txTemplate.executeWithoutResult(status -> {
            Rol rolJudicial = rolRepository.findByNombreRol("PERSONAL_JUDICIAL").orElseThrow();

            activeUser = usuarioRepository.findByUsernameIgnoreCase("aud.operador")
                    .orElseGet(() -> {
                        Usuario u = new Usuario("Operador", "Auditor", "aud.operador",
                                "fixture-user-010@example.test", passwordEncoder.encode("ClaveValida2026!"));
                        u.addRol(rolJudicial);
                        return usuarioRepository.saveAndFlush(u);
                    });

            inactiveUser = usuarioRepository.findByUsernameIgnoreCase("aud.inactivo")
                    .orElseGet(() -> {
                        Usuario u = new Usuario("Inactivo", "Auditor", "aud.inactivo",
                                "fixture-user-009@example.test", passwordEncoder.encode("ClaveInactiva2026!"));
                        u.setEstado(false);
                        u.addRol(rolJudicial);
                        return usuarioRepository.saveAndFlush(u);
                    });
        });
    }

    @Test
    @DisplayName("REQUIRES_NEW persiste auditoría de seguridad incluso cuando la transacción externa hace rollback")
    void requiresNewAuditSurvivesOuterRollback() {
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        String markerId = "rb-" + UUID.randomUUID();

        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
            auditoriaIdentityService.registrarEventoIndependiente(
                    activeUser.getIdUsuario(),
                    activeUser.getUsername(),
                    "LOGIN_FALLIDO",
                    "autenticacion",
                    markerId,
                    Map.of("motivo", "rollback_externo_simulado", "password", "NoDebeGuardarse"),
                    "10.10.0.5"
            );
            throw new IllegalStateException("Rollback forzado de prueba");
        })).isInstanceOf(IllegalStateException.class);

        List<AuditoriaIdentity> persisted = auditoriaRepository.findByEntidadAndIdEntidad("autenticacion", markerId);
        assertThat(persisted).hasSize(1);
        assertThat(persisted.get(0).getOperacion()).isEqualTo("LOGIN_FALLIDO");
        assertThat(persisted.get(0).getDetalles()).doesNotContain("NoDebeGuardarse").doesNotContain("password");
    }

    @Test
    @DisplayName("Ciclo completo login fallido/bloqueado/inactivo/exitoso, refresh, reuso comprometido y logout registra auditoría sin secretos")
    void fullAuthLifecycleAuditsEventsWithoutExposingSecrets() {
        String ip = "192.168.50.10";
        String userAgent = "JUnit-Integration";

        // 1. Login exitoso + refresh + reuso comprometido + logout exitoso/denegado
        LoginResponse loginOk = authenticationService.login(
                new LoginRequest("aud.operador", "ClaveValida2026!"), ip, userAgent);

        TokenResponse rotated = authenticationService.refresh(
                new RefreshTokenRequest(loginOk.refreshToken()), ip, userAgent);

        // Reutilización del refresh token ya rotado -> TOKEN_REUSO_COMPROMETIDO
        assertThatThrownBy(() -> authenticationService.refresh(
                new RefreshTokenRequest(loginOk.refreshToken()), ip, userAgent))
                .isInstanceOf(TokenCompromisedException.class);

        // Otro login para probar logout exitoso y denegado
        LoginResponse secondLogin = authenticationService.login(
                new LoginRequest("aud.operador", "ClaveValida2026!"), ip, userAgent);

        // Logout denegado si un actor distinto intenta revocar token ajeno
        assertThatThrownBy(() -> tokenService.revokeTokenForUser(secondLogin.refreshToken(), UUID.randomUUID(), ip))
                .isInstanceOf(AccessDeniedException.class);

        // Logout exitoso del titular
        tokenService.revokeTokenForUser(secondLogin.refreshToken(), activeUser.getIdUsuario(), ip);

        // 2. Cuenta inactiva -> LOGIN_CUENTA_INACTIVA
        assertThatThrownBy(() -> authenticationService.login(
                new LoginRequest("aud.inactivo", "ClaveInactiva2026!"), ip, userAgent))
                .isInstanceOf(AccountDisabledException.class);

        // 3. 5 intentos fallidos -> LOGIN_FALLIDO x5 y LOGIN_BLOQUEADO en 5to y 6to intento
        for (int i = 0; i < 4; i++) {
            final int attempt = i;
            assertThatThrownBy(() -> authenticationService.login(
                    new LoginRequest("aud.operador", "ClaveErronea!" + attempt), ip, userAgent))
                    .isInstanceOf(InvalidCredentialsException.class);
        }
        assertThatThrownBy(() -> authenticationService.login(
                new LoginRequest("aud.operador", "ClaveErronea5!"), ip, userAgent))
                .isInstanceOf(AccountLockedException.class);
        assertThatThrownBy(() -> authenticationService.login(
                new LoginRequest("aud.operador", "ClaveValida2026!"), ip, userAgent))
                .isInstanceOf(AccountLockedException.class);

        List<AuditoriaIdentity> allAudits = auditoriaRepository.findAll();
        assertThat(allAudits)
                .extracting(AuditoriaIdentity::getOperacion)
                .contains(
                        "LOGIN_EXITOSO",
                        "TOKEN_RENOVADO",
                        "TOKEN_REUSO_COMPROMETIDO",
                        "LOGOUT_DENEGADO",
                        "LOGOUT_EXITOSO",
                        "LOGIN_CUENTA_INACTIVA",
                        "LOGIN_FALLIDO",
                        "LOGIN_BLOQUEADO"
                );

        // Invariante estricta: ningún secreto, contraseña, JWT ni refresh token aparece en detalles
        for (AuditoriaIdentity entry : allAudits) {
            if (entry.getDetalles() != null) {
                assertThat(entry.getDetalles())
                        .doesNotContain("ClaveValida2026!")
                        .doesNotContain("ClaveInactiva2026!")
                        .doesNotContain("ClaveErronea")
                        .doesNotContain(loginOk.accessToken())
                        .doesNotContain(loginOk.refreshToken())
                        .doesNotContain(rotated.accessToken())
                        .doesNotContain(rotated.refreshToken())
                        .doesNotContain(secondLogin.refreshToken());
            }
        }
    }

    @Test
    @DisplayName("AUD-F1: Fallo al registrar auditoría LOGIN_EXITOSO revierte atómicamente el refresh_token en PostgreSQL 16")
    void auditFailureOnLoginExitosoRollsBackRefreshToken() {
        Usuario rollbackUser = new TransactionTemplate(transactionManager).execute(status -> {
            Rol rolJudicial = rolRepository.findByNombreRol("PERSONAL_JUDICIAL").orElseThrow();
            String unique = "rb.login." + UUID.randomUUID().toString().substring(0, 8);
            Usuario u = new Usuario("Rollback", "Login", unique, unique + "@pj.gob.pe",
                    passwordEncoder.encode("LoginRollback#2026"));
            u.addRol(rolJudicial);
            return usuarioRepository.saveAndFlush(u);
        });

        Mockito.doThrow(new IllegalStateException("Fallo simulado de auditoría LOGIN_EXITOSO"))
                .when(auditoriaIdentityService)
                .registrarEvento(
                        Mockito.eq(rollbackUser.getIdUsuario()),
                        Mockito.any(),
                        Mockito.eq("LOGIN_EXITOSO"),
                        Mockito.any(),
                        Mockito.any(),
                        Mockito.any(),
                        Mockito.any()
                );

        try {
            assertThatThrownBy(() -> authenticationService.login(
                    new LoginRequest(rollbackUser.getUsername(), "LoginRollback#2026"),
                    "10.55.1.1", "JUnit-Rollback"))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            Mockito.reset(auditoriaIdentityService);
        }

        assertThat(refreshTokenRepository.findByUsuario_IdUsuario(rollbackUser.getIdUsuario())).isEmpty();
        assertThat(auditoriaRepository.findByEntidadAndIdEntidad("sesion", rollbackUser.getIdUsuario().toString()))
                .noneMatch(a -> "LOGIN_EXITOSO".equals(a.getOperacion()));
    }
}
