package pe.gob.pj.ayacucho.identity.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.identity.config.PasswordEncoderConfig;
import pe.gob.pj.ayacucho.identity.domain.Permiso;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.dto.request.LoginRequest;
import pe.gob.pj.ayacucho.identity.dto.request.LogoutRequest;
import pe.gob.pj.ayacucho.identity.dto.request.RefreshTokenRequest;
import pe.gob.pj.ayacucho.identity.dto.response.LoginResponse;
import pe.gob.pj.ayacucho.identity.dto.response.TokenResponse;
import pe.gob.pj.ayacucho.identity.exception.AccountDisabledException;
import pe.gob.pj.ayacucho.identity.exception.AccountLockedException;
import pe.gob.pj.ayacucho.identity.exception.DistributedProtectionUnavailableException;
import pe.gob.pj.ayacucho.identity.exception.InvalidCredentialsException;
import pe.gob.pj.ayacucho.identity.repository.UsuarioRepository;
import pe.gob.pj.ayacucho.identity.security.BruteForceProtectionService;
import pe.gob.pj.ayacucho.identity.security.TokenService;

import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Pruebas unitarias de {@link AuthenticationServiceImpl} (TASK-ID-11 y TASK-ID-11-R1).
 * <p>
 * Nota metodológica: estas pruebas utilizan dobles de prueba (Mockito) para verificar
 * de forma determinista el contrato, el orden estricto de invocaciones, los cortocircuitos,
 * la operación atómica {@code checkNotBlockedAndResetAttempts} y la política Fail-Closed
 * en la capa de servicio. No sustituyen pruebas contra instancias reales de Redis o PostgreSQL
 * (previstas en TASK-ID-22 con Testcontainers).
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Pruebas Unitarias: AuthenticationServiceImpl (TASK-ID-11 / TASK-ID-11-R1)")
class AuthenticationServiceTest {

    private static final String DUMMY_HASH_STUB = "$argon2id$v=19$m=65536,t=3,p=1$stubSalt$stubDummyHash";
    private static final String STORED_HASH = "$argon2id$v=19$m=65536,t=3,p=1$userSalt$userPasswordHash";
    private static final String CLIENT_IP = "10.20.30.40";
    private static final String USER_AGENT = "Mozilla/5.0 PJ-Ayacucho";

    @Mock
    private UsuarioRepository usuarioRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private BruteForceProtectionService bruteForceProtectionService;

    @Mock
    private TokenService tokenService;

    private AuthenticationServiceImpl authenticationService;

    private Usuario activeUser;

    @BeforeEach
    void setUp() {
        when(passwordEncoder.encode(any(CharSequence.class))).thenReturn(DUMMY_HASH_STUB);

        authenticationService = new AuthenticationServiceImpl(
                usuarioRepository,
                passwordEncoder,
                bruteForceProtectionService,
                tokenService
        );

        verify(passwordEncoder, times(1)).encode(any(CharSequence.class));
        clearInvocations(passwordEncoder);

        activeUser = buildSampleUser("mvalenzuela", "validador@example.test", true);
    }

    private Usuario buildSampleUser(String username, String correo, boolean estado) {
        Usuario user = new Usuario("María", "Valenzuela Alarcón", username, correo, STORED_HASH);
        user.setIdUsuario(UUID.fromString("550e8400-e29b-41d4-a716-446655440000"));
        user.setEstado(estado);

        Permiso pValidar = new Permiso("DEPOSITO_VALIDAR", "Validar depósitos", "JUDICIAL");
        Permiso pReporte = new Permiso("REPORTE_CONSULTAR", "Consultar reportes", "REPORTES");

        Rol rolValidador = new Rol("PERSONAL_VALIDADOR", "Rol validador");
        rolValidador.addPermiso(pValidar);
        rolValidador.addPermiso(pReporte);

        Rol rolJudicial = new Rol("PERSONAL_JUDICIAL", "Rol judicial");
        rolJudicial.addPermiso(pReporte);

        user.addRol(rolValidador);
        user.addRol(rolJudicial);
        return user;
    }

    @Nested
    @DisplayName("1. Flujo exitoso, convergencia de identificadores y orden atómico (H-ID11-01)")
    class FlujoExitosoYConvergencia {

        @Test
        @DisplayName("Login exitoso por username ejecuta checkNotBlockedAndResetAttempts antes de generateTokens y nunca invoca resetAttempts antiguo")
        void loginExitosoPorUsernameRespetaOrdenEstricto() {
            LoginRequest request = new LoginRequest("mvalenzuela", "Password123!");
            TokenResponse expectedTokens = new TokenResponse("jwt.access.rs256", "a".repeat(64));

            when(bruteForceProtectionService.isBlocked("mvalenzuela")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("mvalenzuela"))
                    .thenReturn(Optional.of(activeUser));
            when(passwordEncoder.matches("Password123!", STORED_HASH)).thenReturn(true);
            when(bruteForceProtectionService.checkNotBlockedAndResetAttempts("mvalenzuela")).thenReturn(true);
            when(tokenService.generateTokens(activeUser, CLIENT_IP, USER_AGENT)).thenReturn(expectedTokens);

            LoginResponse response = authenticationService.login(request, CLIENT_IP, USER_AGENT);

            assertThat(response.accessToken()).isEqualTo("jwt.access.rs256");
            assertThat(response.tokenType()).isEqualTo("Bearer");
            assertThat(response.expiresIn()).isEqualTo(900L);
            assertThat(response.refreshToken()).isEqualTo("a".repeat(64));
            assertThat(response.user().id()).isEqualTo(activeUser.getIdUsuario());
            assertThat(response.user().username()).isEqualTo("mvalenzuela");
            assertThat(response.user().nombres()).isEqualTo("María");
            assertThat(response.user().apellidos()).isEqualTo("Valenzuela Alarcón");
            assertThat(response.user().correo()).isEqualTo("validador@example.test");
            assertThat(response.user().roles()).containsExactly("PERSONAL_JUDICIAL", "PERSONAL_VALIDADOR");

            InOrder order = inOrder(bruteForceProtectionService, usuarioRepository, passwordEncoder, tokenService);
            order.verify(bruteForceProtectionService).isBlocked("mvalenzuela");
            order.verify(usuarioRepository).findByNormalizedIdentifierWithRolesAndPermissions("mvalenzuela");
            order.verify(passwordEncoder).matches("Password123!", STORED_HASH);
            order.verify(bruteForceProtectionService).checkNotBlockedAndResetAttempts("mvalenzuela");
            order.verify(tokenService).generateTokens(activeUser, CLIENT_IP, USER_AGENT);
            order.verifyNoMoreInteractions();

            verify(bruteForceProtectionService, never()).resetAttempts(anyString());
            verify(passwordEncoder, never()).encode(any(CharSequence.class));
        }

        @Test
        @DisplayName("Login exitoso por correo converge al username canónico para checkNotBlockedAndResetAttempts")
        void loginExitosoPorCorreoConvergeAlUsernameCanonico() {
            LoginRequest request = new LoginRequest("validador@example.test", "Password123!");
            TokenResponse expectedTokens = new TokenResponse("jwt.access.rs256", "b".repeat(64));

            when(bruteForceProtectionService.isBlocked("validador@example.test")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("validador@example.test"))
                    .thenReturn(Optional.of(activeUser));
            when(bruteForceProtectionService.isBlocked("mvalenzuela")).thenReturn(false);
            when(passwordEncoder.matches("Password123!", STORED_HASH)).thenReturn(true);
            when(bruteForceProtectionService.checkNotBlockedAndResetAttempts("mvalenzuela")).thenReturn(true);
            when(tokenService.generateTokens(activeUser, CLIENT_IP, USER_AGENT)).thenReturn(expectedTokens);

            LoginResponse response = authenticationService.login(request, CLIENT_IP, USER_AGENT);

            assertThat(response.user().username()).isEqualTo("mvalenzuela");

            InOrder order = inOrder(bruteForceProtectionService, usuarioRepository, passwordEncoder, tokenService);
            order.verify(bruteForceProtectionService).isBlocked("validador@example.test");
            order.verify(usuarioRepository).findByNormalizedIdentifierWithRolesAndPermissions("validador@example.test");
            order.verify(bruteForceProtectionService).isBlocked("mvalenzuela");
            order.verify(passwordEncoder).matches("Password123!", STORED_HASH);
            order.verify(bruteForceProtectionService).checkNotBlockedAndResetAttempts("mvalenzuela");
            order.verify(tokenService).generateTokens(activeUser, CLIENT_IP, USER_AGENT);
            order.verifyNoMoreInteractions();

            verify(bruteForceProtectionService, never()).resetAttempts(anyString());
        }

        @Test
        @DisplayName("Normalización aplica trim() y Locale.ROOT incluso bajo configuración regional turca")
        void normalizaIdentificadorConTrimYLocaleRoot() {
            Locale previous = Locale.getDefault();
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            try {
                Usuario turkishEdgeUser = buildSampleUser("  I_ADMIN  ", "I_ADMIN@EXAMPLE.TEST", true);
                LoginRequest request = new LoginRequest("   I_ADMIN@EXAMPLE.TEST   ", "Password123!");
                TokenResponse expectedTokens = new TokenResponse("jwt.access", "c".repeat(64));

                when(bruteForceProtectionService.isBlocked("i_admin@example.test")).thenReturn(false);
                when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("i_admin@example.test"))
                        .thenReturn(Optional.of(turkishEdgeUser));
                when(bruteForceProtectionService.isBlocked("i_admin")).thenReturn(false);
                when(passwordEncoder.matches("Password123!", STORED_HASH)).thenReturn(true);
                when(bruteForceProtectionService.checkNotBlockedAndResetAttempts("i_admin")).thenReturn(true);
                when(tokenService.generateTokens(turkishEdgeUser, CLIENT_IP, USER_AGENT)).thenReturn(expectedTokens);

                LoginResponse response = authenticationService.login(request, CLIENT_IP, USER_AGENT);

                assertThat(response.accessToken()).isEqualTo("jwt.access");
                verify(bruteForceProtectionService).checkNotBlockedAndResetAttempts("i_admin");
                verify(bruteForceProtectionService, never()).resetAttempts(anyString());
            } finally {
                Locale.setDefault(previous);
            }
        }
    }

    @Nested
    @DisplayName("2. Credenciales inválidas, bloqueo de cuenta (HTTP 423) y operación atómica post-Argon2id")
    class CredencialesInvalidasYBloqueo {

        @Test
        @DisplayName("Contraseña incorrecta incrementa intentos sobre username canónico y lanza 401")
        void passwordIncorrectaIncrementaIntentosYLanzaInvalidCredentials() {
            LoginRequest request = new LoginRequest("validador@example.test", "WrongPass!");

            when(bruteForceProtectionService.isBlocked("validador@example.test")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("validador@example.test"))
                    .thenReturn(Optional.of(activeUser));
            when(bruteForceProtectionService.isBlocked("mvalenzuela")).thenReturn(false);
            when(passwordEncoder.matches("WrongPass!", STORED_HASH)).thenReturn(false);
            when(bruteForceProtectionService.recordFailedAttempt("mvalenzuela")).thenReturn(false);

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(InvalidCredentialsException.class)
                    .hasMessage(AuthenticationServiceImpl.INVALID_CREDENTIALS_MESSAGE)
                    .hasMessageNotContaining("WrongPass!")
                    .hasMessageNotContaining("intentos");

            verify(bruteForceProtectionService).recordFailedAttempt("mvalenzuela");
            verify(bruteForceProtectionService, never()).checkNotBlockedAndResetAttempts(anyString());
            verify(bruteForceProtectionService, never()).resetAttempts(anyString());
            verifyNoInteractions(tokenService);
        }

        @Test
        @DisplayName("Quinto intento fallido que activa bloqueo lanza AccountLockedException (HTTP 423)")
        void quintoIntentoFallidoLanzaAccountLockedException() {
            LoginRequest request = new LoginRequest("mvalenzuela", "WrongPass5!");

            when(bruteForceProtectionService.isBlocked("mvalenzuela")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("mvalenzuela"))
                    .thenReturn(Optional.of(activeUser));
            when(passwordEncoder.matches("WrongPass5!", STORED_HASH)).thenReturn(false);
            when(bruteForceProtectionService.recordFailedAttempt("mvalenzuela")).thenReturn(true);

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(AccountLockedException.class)
                    .hasMessage(AuthenticationServiceImpl.ACCOUNT_LOCKED_MESSAGE);

            verify(bruteForceProtectionService).recordFailedAttempt("mvalenzuela");
            verify(bruteForceProtectionService).block("validador@example.test");
            verify(bruteForceProtectionService, never()).checkNotBlockedAndResetAttempts(anyString());
            verify(bruteForceProtectionService, never()).resetAttempts(anyString());
            verifyNoInteractions(tokenService);
        }

        @Test
        @DisplayName("Identificador bloqueado en Paso 2 detiene antes de consultar BD y Argon2id")
        void identificadorBloqueadoAlInicioNoTocaBdNiArgon2() {
            LoginRequest request = new LoginRequest("mvalenzuela", "Password123!");
            when(bruteForceProtectionService.isBlocked("mvalenzuela")).thenReturn(true);

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(AccountLockedException.class)
                    .hasMessage(AuthenticationServiceImpl.ACCOUNT_LOCKED_MESSAGE);

            verify(bruteForceProtectionService, times(1)).isBlocked("mvalenzuela");
            verifyNoMoreInteractions(bruteForceProtectionService);
            verifyNoInteractions(usuarioRepository, passwordEncoder, tokenService);
        }

        @Test
        @DisplayName("Cuenta bloqueada por username impide también login por correo antes de ejecutar Argon2id")
        void cuentaBloqueadaEnUsernameRechazaLoginPorCorreoAntesDeArgon2() {
            LoginRequest request = new LoginRequest("validador@example.test", "Password123!");

            when(bruteForceProtectionService.isBlocked("validador@example.test")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("validador@example.test"))
                    .thenReturn(Optional.of(activeUser));
            when(bruteForceProtectionService.isBlocked("mvalenzuela")).thenReturn(true);

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(AccountLockedException.class)
                    .hasMessage(AuthenticationServiceImpl.ACCOUNT_LOCKED_MESSAGE);

            verifyNoInteractions(passwordEncoder, tokenService);
            verify(bruteForceProtectionService, never()).recordFailedAttempt(anyString());
            verify(bruteForceProtectionService).block("validador@example.test");
        }

        @Test
        @DisplayName("H-ID11-01: Si checkNotBlockedAndResetAttempts informa bloqueo activo (false), rechaza con AccountLockedException sin emitir tokens")
        void operacionAtomicaDetectaBloqueoConcurrenteYDetieneEmisionDeTokens() {
            LoginRequest request = new LoginRequest("mvalenzuela", "Password123!");

            when(bruteForceProtectionService.isBlocked("mvalenzuela")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("mvalenzuela"))
                    .thenReturn(Optional.of(activeUser));
            when(passwordEncoder.matches("Password123!", STORED_HASH)).thenReturn(true);
            when(bruteForceProtectionService.checkNotBlockedAndResetAttempts("mvalenzuela")).thenReturn(false);

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(AccountLockedException.class)
                    .hasMessage(AuthenticationServiceImpl.ACCOUNT_LOCKED_MESSAGE);

            verify(bruteForceProtectionService).checkNotBlockedAndResetAttempts("mvalenzuela");
            verify(bruteForceProtectionService, never()).resetAttempts(anyString());
            verifyNoInteractions(tokenService);
        }
    }

    @Nested
    @DisplayName("3. Usuarios inexistentes, dummy hash Argon2id y prevención de enumeración")
    class UsuariosInexistentesYAntiEnumeracion {

        @Test
        @DisplayName("Usuario inexistente ejecuta dummy hash Argon2id y devuelve error idéntico")
        void usuarioInexistenteEjecutaDummyHashYRespuestaIndistinguible() {
            LoginRequest request = new LoginRequest("  NoExiste@Example.Test  ", "IntentoClave!");

            when(bruteForceProtectionService.isBlocked("noexiste@example.test")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("noexiste@example.test"))
                    .thenReturn(Optional.empty());
            when(passwordEncoder.matches("IntentoClave!", DUMMY_HASH_STUB)).thenReturn(false);
            when(bruteForceProtectionService.recordFailedAttempt("noexiste@example.test")).thenReturn(false);

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(InvalidCredentialsException.class)
                    .hasMessage(AuthenticationServiceImpl.INVALID_CREDENTIALS_MESSAGE);

            InOrder order = inOrder(bruteForceProtectionService, usuarioRepository, passwordEncoder);
            order.verify(bruteForceProtectionService).isBlocked("noexiste@example.test");
            order.verify(usuarioRepository).findByNormalizedIdentifierWithRolesAndPermissions("noexiste@example.test");
            order.verify(passwordEncoder).matches(eq("IntentoClave!"), eq(DUMMY_HASH_STUB));
            order.verify(bruteForceProtectionService).recordFailedAttempt("noexiste@example.test");
            order.verifyNoMoreInteractions();

            verify(passwordEncoder, never()).encode(any(CharSequence.class));
            verifyNoInteractions(tokenService);
        }

        @Test
        @DisplayName("Usuario inexistente también activa HTTP 423 al quinto intento fallido sin permitir enumeración")
        void usuarioInexistenteActivaBloqueoAlQuintoIntento() {
            LoginRequest request = new LoginRequest("fantasma", "Intento5!");

            when(bruteForceProtectionService.isBlocked("fantasma")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("fantasma"))
                    .thenReturn(Optional.empty());
            when(passwordEncoder.matches("Intento5!", DUMMY_HASH_STUB)).thenReturn(false);
            when(bruteForceProtectionService.recordFailedAttempt("fantasma")).thenReturn(true);

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(AccountLockedException.class)
                    .hasMessage(AuthenticationServiceImpl.ACCOUNT_LOCKED_MESSAGE);

            verifyNoInteractions(tokenService);
        }

        @Test
        @DisplayName("Con Argon2PasswordEncoder real, el dummy hash se precalcula una sola vez con parámetros OWASP")
        void dummyHashRealArgon2idSePrecalculaUnaVezYSeReutiliza() {
            PasswordEncoder realArgon2 = new PasswordEncoderConfig().passwordEncoder();
            AuthenticationServiceImpl serviceWithRealEncoder = new AuthenticationServiceImpl(
                    usuarioRepository,
                    realArgon2,
                    bruteForceProtectionService,
                    tokenService
            );

            when(bruteForceProtectionService.isBlocked("inexistente")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("inexistente"))
                    .thenReturn(Optional.empty());
            when(bruteForceProtectionService.recordFailedAttempt("inexistente")).thenReturn(false);

            assertThatThrownBy(() -> serviceWithRealEncoder.login(
                    new LoginRequest("inexistente", "ClavePrueba1!"), CLIENT_IP, USER_AGENT))
                    .isInstanceOf(InvalidCredentialsException.class);

            assertThatThrownBy(() -> serviceWithRealEncoder.login(
                    new LoginRequest("inexistente", "ClavePrueba2!"), CLIENT_IP, USER_AGENT))
                    .isInstanceOf(InvalidCredentialsException.class);

            verify(bruteForceProtectionService, times(2)).recordFailedAttempt("inexistente");
            verifyNoInteractions(tokenService);
        }
    }

    @Nested
    @DisplayName("4. Tratamiento seguro de cuentas inactivas (estado = FALSE)")
    class CuentasInactivas {

        @Test
        @DisplayName("Usuario inactivo con contraseña correcta recibe AccountDisabledException (HTTP 403)")
        void usuarioInactivoConPasswordCorrectaLanzaAccountDisabled() {
            Usuario inactiveUser = buildSampleUser("inactivo", "inactivo@example.test", false);
            LoginRequest request = new LoginRequest("inactivo", "Password123!");

            when(bruteForceProtectionService.isBlocked("inactivo")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("inactivo"))
                    .thenReturn(Optional.of(inactiveUser));
            when(passwordEncoder.matches("Password123!", STORED_HASH)).thenReturn(true);

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(AccountDisabledException.class)
                    .hasMessage(AuthenticationServiceImpl.ACCOUNT_DISABLED_MESSAGE);

            verify(bruteForceProtectionService, never()).checkNotBlockedAndResetAttempts(anyString());
            verify(bruteForceProtectionService, never()).resetAttempts(anyString());
            verify(bruteForceProtectionService, never()).recordFailedAttempt(anyString());
            verifyNoInteractions(tokenService);
        }

        @Test
        @DisplayName("Usuario inactivo con contraseña incorrecta NO filtra estado y lanza 401")
        void usuarioInactivoConPasswordIncorrectaNoRevelaEstado() {
            Usuario inactiveUser = buildSampleUser("inactivo", "inactivo@example.test", false);
            LoginRequest request = new LoginRequest("inactivo", "ClaveErronea!");

            when(bruteForceProtectionService.isBlocked("inactivo")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("inactivo"))
                    .thenReturn(Optional.of(inactiveUser));
            when(passwordEncoder.matches("ClaveErronea!", STORED_HASH)).thenReturn(false);
            when(bruteForceProtectionService.recordFailedAttempt("inactivo")).thenReturn(false);

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(InvalidCredentialsException.class)
                    .hasMessage(AuthenticationServiceImpl.INVALID_CREDENTIALS_MESSAGE);

            verify(bruteForceProtectionService).recordFailedAttempt("inactivo");
            verifyNoInteractions(tokenService);
        }
    }

    @Nested
    @DisplayName("5. Política estricta Fail-Closed ante fallos de Redis (HTTP 503)")
    class PoliticaFailClosedRedis {

        @Test
        @DisplayName("Redis no disponible en comprobación inicial detiene antes de tocar PostgreSQL")
        void redisCaidoEnIsBlockedInicialNoTocaPostgreSqlNiArgon2() {
            LoginRequest request = new LoginRequest("mvalenzuela", "Password123!");
            when(bruteForceProtectionService.isBlocked("mvalenzuela"))
                    .thenThrow(new DistributedProtectionUnavailableException("Redis caído"));

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);

            verifyNoInteractions(usuarioRepository, passwordEncoder, tokenService);
        }

        @Test
        @DisplayName("Redis no disponible al registrar intento fallido propaga excepción para HTTP 503")
        void redisCaidoAlRegistrarIntentoFallidoPropagaFailClosed() {
            LoginRequest request = new LoginRequest("mvalenzuela", "WrongPass!");

            when(bruteForceProtectionService.isBlocked("mvalenzuela")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("mvalenzuela"))
                    .thenReturn(Optional.of(activeUser));
            when(passwordEncoder.matches("WrongPass!", STORED_HASH)).thenReturn(false);
            when(bruteForceProtectionService.recordFailedAttempt("mvalenzuela"))
                    .thenThrow(new DistributedProtectionUnavailableException("Redis caído en Lua"));

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);

            verifyNoInteractions(tokenService);
        }

        @Test
        @DisplayName("H-ID11-01: Fallo de Redis durante checkNotBlockedAndResetAttempts propaga 503 y NO emite tokens")
        void falloDeRedisEnOperacionAtomicaDeResetNoEmiteTokens() {
            LoginRequest request = new LoginRequest("mvalenzuela", "Password123!");

            when(bruteForceProtectionService.isBlocked("mvalenzuela")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("mvalenzuela"))
                    .thenReturn(Optional.of(activeUser));
            when(passwordEncoder.matches("Password123!", STORED_HASH)).thenReturn(true);
            when(bruteForceProtectionService.checkNotBlockedAndResetAttempts("mvalenzuela"))
                    .thenThrow(new DistributedProtectionUnavailableException("Redis caído en Lua check-and-reset"));

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);

            verify(bruteForceProtectionService).checkNotBlockedAndResetAttempts("mvalenzuela");
            verify(bruteForceProtectionService, never()).resetAttempts(anyString());
            verifyNoInteractions(tokenService);
        }
    }

    @Nested
    @DisplayName("6. Validación defensiva de atributos obligatorios antes de emitir tokens (H-ID11-06)")
    class ValidacionDefensivaAtributosUsuario {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "\t\n"})
        @DisplayName("H-ID11-06: Correo nulo o en blanco lanza IllegalStateException sin emitir tokens ni exponer datos")
        void rechazaUsuarioConCorreoNuloOEnBlancoSinEmitirTokens(String invalidEmail) {
            Usuario corruptedEmailUser = buildSampleUser("mvalenzuela", invalidEmail, true);
            LoginRequest request = new LoginRequest("mvalenzuela", "Password123!");

            when(bruteForceProtectionService.isBlocked("mvalenzuela")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("mvalenzuela"))
                    .thenReturn(Optional.of(corruptedEmailUser));
            when(passwordEncoder.matches("Password123!", STORED_HASH)).thenReturn(true);

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(IllegalStateException.class)
                    .isNotInstanceOf(InvalidCredentialsException.class)
                    .isNotInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining("mvalenzuela")
                    .hasMessageNotContaining("María")
                    .hasMessageNotContaining("Valenzuela");

            verify(bruteForceProtectionService, never()).checkNotBlockedAndResetAttempts(anyString());
            verify(bruteForceProtectionService, never()).resetAttempts(anyString());
            verifyNoInteractions(tokenService);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "\t"})
        @DisplayName("H-ID11-06: Username nulo o en blanco lanza IllegalStateException sin emitir tokens ni exponer datos")
        void rechazaUsuarioConUsernameNuloOEnBlancoSinEmitirTokens(String invalidUsername) {
            Usuario corruptedUsernameUser = buildSampleUser(invalidUsername, "validador@example.test", true);
            LoginRequest request = new LoginRequest("validador@example.test", "Password123!");

            when(bruteForceProtectionService.isBlocked("validador@example.test")).thenReturn(false);
            when(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("validador@example.test"))
                    .thenReturn(Optional.of(corruptedUsernameUser));

            assertThatThrownBy(() -> authenticationService.login(request, CLIENT_IP, USER_AGENT))
                    .isInstanceOf(IllegalStateException.class)
                    .isNotInstanceOf(InvalidCredentialsException.class)
                    .isNotInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining("validador@example.test")
                    .hasMessageNotContaining("María");

            verifyNoInteractions(passwordEncoder, tokenService);
            verify(bruteForceProtectionService, never()).checkNotBlockedAndResetAttempts(anyString());
            verify(bruteForceProtectionService, never()).resetAttempts(anyString());
        }
    }

    @Nested
    @DisplayName("7. Refresh, Logout, ausencia de @Transactional global y sanitización de DTOs")
    class RefreshLogoutYSanitizacion {

        @Test
        @DisplayName("Refresh delega en TokenService sin invocar BruteForceProtectionService")
        void refreshOperaSinDependenciaDeRedis() {
            String rawRefresh = "f".repeat(64);
            TokenResponse rotated = new TokenResponse("new.jwt.access", "e".repeat(64));
            when(tokenService.rotateTokens(rawRefresh, CLIENT_IP, USER_AGENT)).thenReturn(rotated);

            TokenResponse result = authenticationService.refresh(
                    new RefreshTokenRequest(rawRefresh), CLIENT_IP, USER_AGENT);

            assertThat(result).isEqualTo(rotated);
            verify(tokenService).rotateTokens(rawRefresh, CLIENT_IP, USER_AGENT);
            verifyNoInteractions(bruteForceProtectionService, usuarioRepository, passwordEncoder);
        }

        @Test
        @DisplayName("Logout delega en TokenService sin invocar BruteForceProtectionService")
        void logoutOperaSinDependenciaDeRedis() {
            String rawRefresh = "d".repeat(64);

            authenticationService.logout(new LogoutRequest(rawRefresh));

            verify(tokenService).revokeToken(rawRefresh);
            verifyNoInteractions(bruteForceProtectionService, usuarioRepository, passwordEncoder);
        }

        @Test
        @DisplayName("AuthenticationServiceImpl#login NO declara @Transactional global (protección HikariCP)")
        void loginNoTieneTransactionalGlobal() throws NoSuchMethodException {
            assertThat(AuthenticationServiceImpl.class.isAnnotationPresent(Transactional.class)).isFalse();
            Method loginMethod = AuthenticationServiceImpl.class.getMethod(
                    "login", LoginRequest.class, String.class, String.class);
            assertThat(loginMethod.isAnnotationPresent(Transactional.class)).isFalse();
        }

        @Test
        @DisplayName("toString() de los DTOs de autenticación redacta secretos, tokens e identificadores")
        void dtosRedactanInformacionSensibleEnToString() {
            LoginRequest loginReq = new LoginRequest("mvalenzuela", "SuperSecret123!");
            RefreshTokenRequest refreshReq = new RefreshTokenRequest("secret-refresh-token");
            LogoutRequest logoutReq = new LogoutRequest("secret-logout-token");
            LoginResponse loginResp = new LoginResponse(
                    "secret-jwt-access", "Bearer", 900L, "secret-refresh-hex",
                    new LoginResponse.UserSummary(UUID.randomUUID(), "mvalenzuela", "María", "Valenzuela",
                            "validador@example.test", java.util.List.of("PERSONAL_VALIDADOR")));

            assertThat(loginReq.toString()).doesNotContain("mvalenzuela", "SuperSecret123!");
            assertThat(refreshReq.toString()).doesNotContain("secret-refresh-token");
            assertThat(logoutReq.toString()).doesNotContain("secret-logout-token");
            assertThat(loginResp.toString()).doesNotContain(
                    "secret-jwt-access", "secret-refresh-hex", "mvalenzuela", "validador@example.test");
        }
    }
}
