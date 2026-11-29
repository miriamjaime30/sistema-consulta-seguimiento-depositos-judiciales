package pe.gob.pj.ayacucho.identity.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import pe.gob.pj.ayacucho.identity.config.BruteForceProperties;
import pe.gob.pj.ayacucho.identity.exception.DistributedProtectionUnavailableException;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pruebas unitarias exhaustivas para {@link BruteForceProtectionServiceImpl} (TASK-ID-10, TASK-ID-10-R1).
 * <p>
 * Nota metodológica: Esta suite verifica el contrato Java, la invocación y serialización de
 * {@link DefaultRedisScript}, la interpretación de respuestas, el endurecimiento de excepciones,
 * la validación defensiva de propiedades y la sanitización de logs mediante dobles de prueba
 * compatibles con {@code mock-maker-subclass} y {@code ReflectionMemberAccessor}.
 * La ejecución real del motor Lua sobre Redis 7 se valida por separado en
 * {@link BruteForceProtectionRedisIntegrationTest}.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Pruebas Unitarias: BruteForceProtectionService (TASK-ID-10-R1, OBS-04)")
class BruteForceProtectionServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    private BruteForceProperties properties;
    private BruteForceProtectionServiceImpl service;

    private Logger serviceLogger;
    private ListAppender<ILoggingEvent> logAppender;

    @BeforeEach
    void setUp() {
        properties = new BruteForceProperties(); // maxAttempts=5, lockDurationMinutes=30, windowMinutes=15
        service = new BruteForceProtectionServiceImpl(redisTemplate, properties);

        serviceLogger = (Logger) LoggerFactory.getLogger(BruteForceProtectionServiceImpl.class);
        logAppender = new ListAppender<>();
        logAppender.start();
        serviceLogger.addAppender(logAppender);
    }

    @AfterEach
    void tearDown() {
        if (serviceLogger != null && logAppender != null) {
            serviceLogger.detachAppender(logAppender);
            logAppender.stop();
        }
    }

    // =========================================================================
    // 1. Consulta de bloqueo, normalización y validación defensiva
    // =========================================================================

    @Nested
    @DisplayName("1. Consulta de bloqueo, normalización y validación defensiva")
    class ValidationAndBlockStatusTests {

        @Test
        @DisplayName("isBlocked retorna true cuando existe bloqueo vigente en Redis")
        void returnsTrueWhenUserIsBlocked() {
            when(redisTemplate.hasKey("auth:blocked:mvalenzuela")).thenReturn(Boolean.TRUE);

            assertThat(service.isBlocked("mvalenzuela")).isTrue();
            verify(redisTemplate).hasKey("auth:blocked:mvalenzuela");
        }

        @Test
        @DisplayName("isBlocked retorna false cuando no existe clave de bloqueo en Redis")
        void returnsFalseWhenUserIsNotBlocked() {
            when(redisTemplate.hasKey("auth:blocked:mvalenzuela")).thenReturn(Boolean.FALSE);

            assertThat(service.isBlocked("mvalenzuela")).isFalse();
            verify(redisTemplate).hasKey("auth:blocked:mvalenzuela");
        }

        @Test
        @DisplayName("Normaliza espacios y mayúsculas con Locale.ROOT en los tres métodos públicos")
        void normalizesIdentifiersAcrossAllMethods() {
            String expectedAttemptsKey = "auth:attempts:validador.judicial@example.test";
            String expectedBlockedKey = "auth:blocked:validador.judicial@example.test";

            when(redisTemplate.hasKey(expectedBlockedKey)).thenReturn(Boolean.FALSE);
            when(redisTemplate.execute(
                    eq(BruteForceProtectionServiceImpl.RECORD_ATTEMPT_SCRIPT),
                    eq(List.of(expectedAttemptsKey, expectedBlockedKey)),
                    eq("5"), eq("900"), eq("1800")
            )).thenReturn(1L);
            when(redisTemplate.delete(expectedAttemptsKey)).thenReturn(Boolean.TRUE);

            String rawInput = "  \t Validador.Judicial@EXAMPLE.TEST \n ";

            assertThat(service.isBlocked(rawInput)).isFalse();
            assertThat(service.recordFailedAttempt(rawInput)).isFalse();
            service.resetAttempts(rawInput);

            verify(redisTemplate).hasKey(expectedBlockedKey);
            verify(redisTemplate).execute(
                    eq(BruteForceProtectionServiceImpl.RECORD_ATTEMPT_SCRIPT),
                    eq(List.of(expectedAttemptsKey, expectedBlockedKey)),
                    eq("5"), eq("900"), eq("1800")
            );
            verify(redisTemplate).delete(expectedAttemptsKey);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "\t", "\n  \r"})
        @DisplayName("Rechaza identificadores nulos o vacíos con IllegalArgumentException sin tocar Redis ni emitir logs ERROR")
        void rejectsNullOrBlankIdentifiers(String invalidIdentifier) {
            assertThatThrownBy(() -> service.isBlocked(invalidIdentifier))
                    .isInstanceOf(IllegalArgumentException.class)
                    .isNotInstanceOf(DistributedProtectionUnavailableException.class);

            assertThatThrownBy(() -> service.recordFailedAttempt(invalidIdentifier))
                    .isInstanceOf(IllegalArgumentException.class)
                    .isNotInstanceOf(DistributedProtectionUnavailableException.class);

            assertThatThrownBy(() -> service.resetAttempts(invalidIdentifier))
                    .isInstanceOf(IllegalArgumentException.class)
                    .isNotInstanceOf(DistributedProtectionUnavailableException.class);

            verifyNoInteractions(redisTemplate);
            assertThat(logAppender.list).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(ints = {0, -1, -50})
        @DisplayName("Rechaza configuraciones inválidas (maxAttempts, windowMinutes o lockDurationMinutes <= 0) con IllegalStateException antes de acceder a Redis")
        void rejectsInvalidConfigurationBeforeAccessingRedis(int invalidValue) {
            BruteForceProperties badMax = new BruteForceProperties();
            badMax.setMaxAttempts(invalidValue);
            BruteForceProtectionServiceImpl svcBadMax = new BruteForceProtectionServiceImpl(redisTemplate, badMax);

            BruteForceProperties badWindow = new BruteForceProperties();
            badWindow.setWindowMinutes(invalidValue);
            BruteForceProtectionServiceImpl svcBadWindow = new BruteForceProtectionServiceImpl(redisTemplate, badWindow);

            BruteForceProperties badLock = new BruteForceProperties();
            badLock.setLockDurationMinutes(invalidValue);
            BruteForceProtectionServiceImpl svcBadLock = new BruteForceProtectionServiceImpl(redisTemplate, badLock);

            for (BruteForceProtectionServiceImpl invalidSvc : List.of(svcBadMax, svcBadWindow, svcBadLock)) {
                assertThatThrownBy(() -> invalidSvc.isBlocked("jrodriguez@example.test"))
                        .isInstanceOf(IllegalStateException.class)
                        .isNotInstanceOf(DistributedProtectionUnavailableException.class)
                        .hasMessageNotContaining("jrodriguez");

                assertThatThrownBy(() -> invalidSvc.recordFailedAttempt("jrodriguez@example.test"))
                        .isInstanceOf(IllegalStateException.class)
                        .isNotInstanceOf(DistributedProtectionUnavailableException.class)
                        .hasMessageNotContaining("jrodriguez");

                assertThatThrownBy(() -> invalidSvc.resetAttempts("jrodriguez@example.test"))
                        .isInstanceOf(IllegalStateException.class)
                        .isNotInstanceOf(DistributedProtectionUnavailableException.class)
                        .hasMessageNotContaining("jrodriguez");
            }

            verifyNoInteractions(redisTemplate);
            assertThat(logAppender.list).isEmpty();
        }

        @Test
        @DisplayName("El constructor no ejecuta operaciones Redis y valida dependencias no nulas")
        void constructorValidatesDependenciesWithoutCallingRedis() {
            BruteForceProtectionServiceImpl freshInstance =
                    new BruteForceProtectionServiceImpl(redisTemplate, properties);
            assertThat(freshInstance).isNotNull();
            verifyNoInteractions(redisTemplate);

            assertThatThrownBy(() -> new BruteForceProtectionServiceImpl(null, properties))
                    .isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> new BruteForceProtectionServiceImpl(redisTemplate, null))
                    .isInstanceOf(NullPointerException.class);
        }
    }

    // =========================================================================
    // 2. Contrato DefaultRedisScript<Long>, claves, argumentos y resultados
    // =========================================================================

    @Nested
    @DisplayName("2. Contrato atómico DefaultRedisScript<Long>, claves, argumentos e interpretación")
    class LuaScriptContractTests {

        @Test
        @DisplayName("Define una instancia reutilizable DefaultRedisScript<Long> con la lógica atómica completa")
        void definesReusableDefaultRedisScriptWithCompleteAtomicLogic() {
            DefaultRedisScript<Long> script = BruteForceProtectionServiceImpl.RECORD_ATTEMPT_SCRIPT;

            assertThat(script).isNotNull();
            assertThat(script.getResultType()).isEqualTo(Long.class);
            assertThat(script.getSha1()).isNotBlank();

            String lua = script.getScriptAsString();
            assertThat(lua)
                    .contains("if redis.call('EXISTS', KEYS[2]) == 1 then")
                    .contains("return maxAttempts")
                    .contains("local current = redis.call('INCR', KEYS[1])")
                    .contains("if current >= maxAttempts then")
                    .contains("redis.call('SET', KEYS[2], '1', 'EX', lockSeconds)")
                    .contains("redis.call('DEL', KEYS[1])")
                    .contains("if current == 1 or redis.call('TTL', KEYS[1]) == -1 then")
                    .contains("redis.call('EXPIRE', KEYS[1], windowSeconds)");
        }

        @Test
        @DisplayName("Invoca redisTemplate.execute con las 2 claves canónicas y argumentos predeterminados (5, 900, 1800) serializables por StringRedisSerializer")
        @SuppressWarnings("unchecked")
        void invokesExecuteWithCanonicalKeysAndDefaultArgumentsInSeconds() {
            when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                    .thenReturn(1L);

            boolean locked = service.recordFailedAttempt("jrodriguez");

            assertThat(locked).isFalse();

            ArgumentCaptor<DefaultRedisScript<Long>> scriptCaptor = ArgumentCaptor.forClass(DefaultRedisScript.class);
            ArgumentCaptor<List<String>> keysCaptor = ArgumentCaptor.forClass(List.class);
            ArgumentCaptor<Object> arg1Captor = ArgumentCaptor.forClass(Object.class);
            ArgumentCaptor<Object> arg2Captor = ArgumentCaptor.forClass(Object.class);
            ArgumentCaptor<Object> arg3Captor = ArgumentCaptor.forClass(Object.class);

            verify(redisTemplate).execute(
                    scriptCaptor.capture(),
                    keysCaptor.capture(),
                    arg1Captor.capture(),
                    arg2Captor.capture(),
                    arg3Captor.capture()
            );

            assertThat(scriptCaptor.getValue()).isSameAs(BruteForceProtectionServiceImpl.RECORD_ATTEMPT_SCRIPT);
            assertThat(keysCaptor.getValue())
                    .containsExactly("auth:attempts:jrodriguez", "auth:blocked:jrodriguez");
            assertThat(arg1Captor.getValue()).isEqualTo("5");
            assertThat(arg2Captor.getValue()).isEqualTo("900");
            assertThat(arg3Captor.getValue()).isEqualTo("1800");

            // Verifica compatibilidad directa con el StringRedisSerializer usado por StringRedisTemplate
            for (Object arg : List.of(arg1Captor.getValue(), arg2Captor.getValue(), arg3Captor.getValue())) {
                assertThat(arg).isInstanceOf(String.class);
                byte[] serialized = StringRedisSerializer.UTF_8.serialize((String) arg);
                assertThat(serialized).isNotEmpty();
            }
        }

        @Test
        @DisplayName("Convierte correctamente configuraciones personalizadas de minutos a segundos")
        void convertsCustomConfigurationToSecondsCorrectly() {
            BruteForceProperties customProps = new BruteForceProperties();
            customProps.setMaxAttempts(3);
            customProps.setWindowMinutes(10);
            customProps.setLockDurationMinutes(60);
            BruteForceProtectionServiceImpl customService =
                    new BruteForceProtectionServiceImpl(redisTemplate, customProps);

            when(redisTemplate.execute(
                    eq(BruteForceProtectionServiceImpl.RECORD_ATTEMPT_SCRIPT),
                    eq(List.of("auth:attempts:cmendoza@example.test", "auth:blocked:cmendoza@example.test")),
                    eq("3"), eq("600"), eq("3600")
            )).thenReturn(3L);

            assertThat(customService.recordFailedAttempt("cmendoza@example.test")).isTrue();

            verify(redisTemplate).execute(
                    eq(BruteForceProtectionServiceImpl.RECORD_ATTEMPT_SCRIPT),
                    eq(List.of("auth:attempts:cmendoza@example.test", "auth:blocked:cmendoza@example.test")),
                    eq("3"), eq("600"), eq("3600")
            );
        }

        @ParameterizedTest
        @ValueSource(longs = {1L, 2L, 3L, 4L})
        @DisplayName("Interpreta resultados Long inferiores a maxAttempts (1..4) como no bloqueado (false)")
        @SuppressWarnings("unchecked")
        void returnsFalseWhenScriptResultIsBelowThreshold(long currentCount) {
            when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                    .thenReturn(currentCount);

            assertThat(service.recordFailedAttempt("jrodriguez")).isFalse();
        }

        @ParameterizedTest
        @ValueSource(longs = {5L, 6L})
        @DisplayName("Interpreta resultados Long iguales o superiores a maxAttempts (5+) como bloqueado (true)")
        @SuppressWarnings("unchecked")
        void returnsTrueWhenScriptResultReachesOrExceedsThreshold(long currentCount) {
            when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                    .thenReturn(currentCount);

            assertThat(service.recordFailedAttempt("jrodriguez")).isTrue();
        }

        @Test
        @DisplayName("resetAttempts elimina únicamente la clave de intentos y nunca elimina un bloqueo")
        void resetAttemptsDeletesOnlyAttemptsKey() {
            when(redisTemplate.delete("auth:attempts:mvalenzuela")).thenReturn(Boolean.TRUE);

            service.resetAttempts("mvalenzuela");

            verify(redisTemplate).delete("auth:attempts:mvalenzuela");
            verify(redisTemplate, never()).delete("auth:blocked:mvalenzuela");
        }

        @Test
        @DisplayName("Simulación en memoria del contrato del script (no sustituye Redis real): si ya está bloqueado no recrea contador ni altera TTL de bloqueo")
        @SuppressWarnings("unchecked")
        void contractSimulationWhenAlreadyBlockedDoesNotRecreateCounterOrExtendLockTtl() {
            Map<String, Long> store = new HashMap<>();
            Map<String, Long> ttlSeconds = new HashMap<>();

            lenient().when(redisTemplate.hasKey(anyString())).thenAnswer(inv -> store.containsKey(inv.getArgument(0)));
            lenient().when(redisTemplate.delete(anyString())).thenAnswer(inv -> {
                String k = inv.getArgument(0);
                ttlSeconds.remove(k);
                return store.remove(k) != null;
            });
            lenient().when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                    .thenAnswer(inv -> {
                        List<String> keys = inv.getArgument(1);
                        String attemptsKey = keys.get(0);
                        String blockedKey = keys.get(1);
                        long maxAttempts = Long.parseLong((String) inv.getArgument(2));
                        long winSec = Long.parseLong((String) inv.getArgument(3));
                        long lockSec = Long.parseLong((String) inv.getArgument(4));

                        if (store.containsKey(blockedKey)) {
                            return maxAttempts;
                        }
                        long current = store.getOrDefault(attemptsKey, 0L) + 1L;
                        store.put(attemptsKey, current);
                        if (current >= maxAttempts) {
                            store.put(blockedKey, 1L);
                            ttlSeconds.put(blockedKey, lockSec);
                            store.remove(attemptsKey);
                            ttlSeconds.remove(attemptsKey);
                            return current;
                        }
                        if (current == 1L || ttlSeconds.getOrDefault(attemptsKey, -1L) == -1L) {
                            ttlSeconds.put(attemptsKey, winSec);
                        }
                        return current;
                    });

            String user = "Validador@Example.Test";

            // 1..4 intentos: ventana de 900s conservada
            assertThat(service.recordFailedAttempt(user)).isFalse();
            ttlSeconds.put("auth:attempts:validador@example.test", 750L); // simula transcurso parcial
            assertThat(service.recordFailedAttempt(user)).isFalse();
            assertThat(ttlSeconds.get("auth:attempts:validador@example.test")).isEqualTo(750L);

            // Simula clave huérfana con TTL = -1 -> reparada a 900s
            ttlSeconds.put("auth:attempts:validador@example.test", -1L);
            assertThat(service.recordFailedAttempt(user)).isFalse(); // intento 3
            assertThat(ttlSeconds.get("auth:attempts:validador@example.test")).isEqualTo(900L);

            assertThat(service.recordFailedAttempt(user)).isFalse(); // intento 4
            assertThat(service.recordFailedAttempt(user)).isTrue();  // intento 5 -> bloquea y borra contador

            assertThat(service.isBlocked(user)).isTrue();
            assertThat(store).doesNotContainKey("auth:attempts:validador@example.test");
            assertThat(ttlSeconds.get("auth:blocked:validador@example.test")).isEqualTo(1800L);

            // Simula que restan 420s del bloqueo vigente: nuevo intento fallido NO recrea contador ni amplía TTL
            ttlSeconds.put("auth:blocked:validador@example.test", 420L);
            assertThat(service.recordFailedAttempt(user)).isTrue();
            assertThat(store).doesNotContainKey("auth:attempts:validador@example.test");
            assertThat(ttlSeconds.get("auth:blocked:validador@example.test")).isEqualTo(420L);

            // resetAttempts no elimina el bloqueo activo
            service.resetAttempts(user);
            assertThat(service.isBlocked(user)).isTrue();
        }
    }

    // =========================================================================
    // 2B. Operación atómica checkNotBlockedAndResetAttempts (TASK-ID-11-R1, H-ID11-01)
    // =========================================================================

    @Nested
    @DisplayName("2B. Operación Lua atómica checkNotBlockedAndResetAttempts (H-ID11-01)")
    class CheckNotBlockedAndResetAttemptsTests {

        @Test
        @DisplayName("Define CHECK_AND_RESET_SCRIPT con verificación EXISTS de bloqueo y DEL exclusivo del contador")
        void definesAtomicCheckAndResetLuaScript() {
            DefaultRedisScript<Long> script = BruteForceProtectionServiceImpl.CHECK_AND_RESET_SCRIPT;

            assertThat(script).isNotNull();
            assertThat(script.getResultType()).isEqualTo(Long.class);
            assertThat(script.getSha1()).isNotBlank();
            assertThat(script.getScriptAsString())
                    .contains("if redis.call('EXISTS', KEYS[2]) == 1 then")
                    .contains("return 0")
                    .contains("redis.call('DEL', KEYS[1])")
                    .contains("return 1")
                    .doesNotContain("redis.call('DEL', KEYS[2])")
                    .doesNotContain("EXPIRE");
        }

        @Test
        @DisplayName("Cuando no existe bloqueo (1L), invoca el script Lua con las claves normalizadas y retorna true")
        void returnsTrueWhenNotBlockedAndResetsAttemptsKey() {
            when(redisTemplate.execute(
                    eq(BruteForceProtectionServiceImpl.CHECK_AND_RESET_SCRIPT),
                    eq(List.of("auth:attempts:mvalenzuela", "auth:blocked:mvalenzuela"))
            )).thenReturn(1L);

            boolean resetOk = service.checkNotBlockedAndResetAttempts("  MValenzuela  ");

            assertThat(resetOk).isTrue();
            verify(redisTemplate).execute(
                    eq(BruteForceProtectionServiceImpl.CHECK_AND_RESET_SCRIPT),
                    eq(List.of("auth:attempts:mvalenzuela", "auth:blocked:mvalenzuela"))
            );
            verify(redisTemplate, never()).delete(anyString());
        }

        @Test
        @DisplayName("Cuando existe bloqueo (0L), retorna false sin eliminar ninguna clave")
        void returnsFalseWhenBlockedWithoutDeletingAnyKey() {
            when(redisTemplate.execute(
                    eq(BruteForceProtectionServiceImpl.CHECK_AND_RESET_SCRIPT),
                    eq(List.of("auth:attempts:mvalenzuela", "auth:blocked:mvalenzuela"))
            )).thenReturn(0L);

            boolean resetOk = service.checkNotBlockedAndResetAttempts("mvalenzuela");

            assertThat(resetOk).isFalse();
            verify(redisTemplate, never()).delete(anyString());
        }

        @Test
        @DisplayName("Simulación en memoria del script: con bloqueo activo conserva intentos y bloqueo; sin bloqueo borra solo intentos")
        @SuppressWarnings("unchecked")
        void contractSimulationPreservesLockAndDeletesOnlyAttemptsWhenUnblocked() {
            Map<String, Long> store = new HashMap<>();
            Map<String, Long> ttlSeconds = new HashMap<>();

            when(redisTemplate.execute(eq(BruteForceProtectionServiceImpl.CHECK_AND_RESET_SCRIPT), anyList()))
                    .thenAnswer(inv -> {
                        List<String> keys = inv.getArgument(1);
                        String attemptsKey = keys.get(0);
                        String blockedKey = keys.get(1);
                        if (store.containsKey(blockedKey)) {
                            return 0L;
                        }
                        store.remove(attemptsKey);
                        ttlSeconds.remove(attemptsKey);
                        return 1L;
                    });

            // Caso 1: existe bloqueo activo y una clave de intentos residual -> no borra ninguna ni altera TTL
            store.put("auth:attempts:user1", 3L);
            store.put("auth:blocked:user1", 1L);
            ttlSeconds.put("auth:blocked:user1", 1200L);

            assertThat(service.checkNotBlockedAndResetAttempts("user1")).isFalse();
            assertThat(store).containsEntry("auth:attempts:user1", 3L);
            assertThat(store).containsEntry("auth:blocked:user1", 1L);
            assertThat(ttlSeconds).containsEntry("auth:blocked:user1", 1200L);

            // Caso 2: no existe bloqueo en user2, mientras user1 sigue bloqueado -> borra solo intentos de user2
            store.put("auth:attempts:user2", 4L);
            assertThat(service.checkNotBlockedAndResetAttempts("user2")).isTrue();
            assertThat(store).doesNotContainKey("auth:attempts:user2");
            assertThat(store).containsEntry("auth:blocked:user1", 1L);
        }

        @Test
        @DisplayName("Redis indisponible en checkNotBlockedAndResetAttempts lanza DistributedProtectionUnavailableException sanitizada")
        void failsClosedWhenRedisIsUnavailableDuringAtomicReset() {
            when(redisTemplate.execute(eq(BruteForceProtectionServiceImpl.CHECK_AND_RESET_SCRIPT), anyList()))
                    .thenThrow(new RedisConnectionFailureException("Connection lost key=auth:blocked:secreto"));

            assertThatThrownBy(() -> service.checkNotBlockedAndResetAttempts("secreto"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class)
                    .hasMessageNotContaining("secreto")
                    .hasNoCause();
        }

        @ParameterizedTest
        @ValueSource(longs = {-1L, 2L, 99L})
        @DisplayName("Resultados nulos o fuera de {0, 1} disparan política Fail-Closed")
        void failsClosedOnNullOrUnexpectedNumericResults(long invalidCode) {
            when(redisTemplate.execute(eq(BruteForceProtectionServiceImpl.CHECK_AND_RESET_SCRIPT), anyList()))
                    .thenReturn(invalidCode);

            assertThatThrownBy(() -> service.checkNotBlockedAndResetAttempts("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);

            when(redisTemplate.execute(eq(BruteForceProtectionServiceImpl.CHECK_AND_RESET_SCRIPT), anyList()))
                    .thenReturn(null);

            assertThatThrownBy(() -> service.checkNotBlockedAndResetAttempts("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"  ", "\t"})
        @DisplayName("Rechaza identificadores vacíos o nulos con IllegalArgumentException antes de tocar Redis")
        void rejectsBlankIdentifierInCheckAndReset(String badId) {
            assertThatThrownBy(() -> service.checkNotBlockedAndResetAttempts(badId))
                    .isInstanceOf(IllegalArgumentException.class)
                    .isNotInstanceOf(DistributedProtectionUnavailableException.class);
            verifyNoInteractions(redisTemplate);
        }
    }

    // =========================================================================
    // 3. Política Fail-Closed acotada y preservación de errores de programación
    // =========================================================================

    @Nested
    @DisplayName("3. Política Fail-Closed, respuestas anómalas, recuperación y no ocultamiento de bugs")
    class FailClosedAndExceptionScopingTests {

        @Test
        @DisplayName("Falla cerrado ante RedisConnectionFailureException, QueryTimeoutException, RedisSystemException y Lettuce RedisException")
        @SuppressWarnings("unchecked")
        void failsClosedOnRedisInfrastructureExceptions() {
            when(redisTemplate.hasKey(anyString()))
                    .thenThrow(new RedisConnectionFailureException("Unable to connect"))
                    .thenThrow(new QueryTimeoutException("Timed out"))
                    .thenThrow(new RedisCommandTimeoutException("Lettuce command timed out"));

            assertThatThrownBy(() -> service.isBlocked("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);
            assertThatThrownBy(() -> service.isBlocked("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);
            assertThatThrownBy(() -> service.isBlocked("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);

            when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                    .thenThrow(new RedisSystemException("LOADING", new RedisException("LOADING")))
                    .thenThrow(new RedisException("Channel closed"));

            assertThatThrownBy(() -> service.recordFailedAttempt("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);
            assertThatThrownBy(() -> service.recordFailedAttempt("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);

            when(redisTemplate.delete(anyString()))
                    .thenThrow(new RedisConnectionFailureException("Connection reset"));

            assertThatThrownBy(() -> service.resetAttempts("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);
        }

        @Test
        @DisplayName("Resultado null en execute, hasKey o delete dispara Fail-Closed")
        @SuppressWarnings("unchecked")
        void failsClosedOnNullResults() {
            when(redisTemplate.hasKey(anyString())).thenReturn(null);
            assertThatThrownBy(() -> service.isBlocked("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);

            when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                    .thenReturn(null);
            assertThatThrownBy(() -> service.recordFailedAttempt("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);

            when(redisTemplate.delete(anyString())).thenReturn(null);
            assertThatThrownBy(() -> service.resetAttempts("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);
        }

        @ParameterizedTest
        @ValueSource(longs = {0L, -1L, -99L})
        @DisplayName("Resultado menor o igual a cero del script dispara Fail-Closed")
        @SuppressWarnings("unchecked")
        void failsClosedOnZeroOrNegativeScriptResult(long anomalousResult) {
            when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                    .thenReturn(anomalousResult);

            assertThatThrownBy(() -> service.recordFailedAttempt("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);
        }

        @Test
        @DisplayName("NO transforma errores de programación (NullPointerException, ClassCastException, IllegalStateException) en DistributedProtectionUnavailableException")
        @SuppressWarnings("unchecked")
        void doesNotMaskProgrammingErrorsAsRedisOutage() {
            when(redisTemplate.hasKey(anyString())).thenThrow(new NullPointerException("bug interno simulado"));
            when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                    .thenThrow(new ClassCastException("cast inválido simulado"));
            when(redisTemplate.delete(anyString())).thenThrow(new IllegalStateException("estado ilegal simulado"));

            assertThatThrownBy(() -> service.isBlocked("mvalenzuela"))
                    .isInstanceOf(NullPointerException.class)
                    .isNotInstanceOf(DistributedProtectionUnavailableException.class);

            assertThatThrownBy(() -> service.recordFailedAttempt("mvalenzuela"))
                    .isInstanceOf(ClassCastException.class)
                    .isNotInstanceOf(DistributedProtectionUnavailableException.class);

            assertThatThrownBy(() -> service.resetAttempts("mvalenzuela"))
                    .isInstanceOf(IllegalStateException.class)
                    .isNotInstanceOf(DistributedProtectionUnavailableException.class);

            assertThat(logAppender.list)
                    .as("Los errores de programación no deben registrarse como falsas caídas de Redis")
                    .isEmpty();
        }

        @Test
        @DisplayName("Recuperación automática: tras un fallo de Redis, la misma instancia vuelve a operar normalmente sin reinicio")
        @SuppressWarnings("unchecked")
        void recoversAutomaticallyAfterRedisRestoresConnectivity() {
            when(redisTemplate.hasKey("auth:blocked:mvalenzuela"))
                    .thenThrow(new RedisConnectionFailureException("Connection refused"))
                    .thenReturn(Boolean.FALSE);

            when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                    .thenThrow(new QueryTimeoutException("Command timed out"))
                    .thenReturn(1L);

            when(redisTemplate.delete("auth:attempts:mvalenzuela"))
                    .thenThrow(new RedisConnectionFailureException("Broken pipe"))
                    .thenReturn(Boolean.TRUE);

            assertThatThrownBy(() -> service.isBlocked("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);
            assertThatThrownBy(() -> service.recordFailedAttempt("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);
            assertThatThrownBy(() -> service.resetAttempts("mvalenzuela"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);

            assertThat(service.isBlocked("mvalenzuela")).isFalse();
            assertThat(service.recordFailedAttempt("mvalenzuela")).isFalse();
            service.resetAttempts("mvalenzuela");

            verify(redisTemplate, times(2)).hasKey("auth:blocked:mvalenzuela");
            verify(redisTemplate, times(2)).execute(any(RedisScript.class), anyList(), any(), any(), any());
            verify(redisTemplate, times(2)).delete("auth:attempts:mvalenzuela");
        }
    }

    // =========================================================================
    // 4. Sanitización estricta de logs y excepciones (RNF-SEC-06)
    // =========================================================================

    @Nested
    @DisplayName("4. Sanitización estricta de logs y mensajes de excepción (RNF-SEC-06)")
    class LogAndExceptionSanitizationTests {

        @Test
        @DisplayName("Registra alerta ERROR constante con únicamente getSimpleName() y sin Throwable adjunto")
        void logsCanonicalErrorAlertWithOnlyExceptionSimpleName() {
            when(redisTemplate.hasKey(anyString()))
                    .thenThrow(new RedisConnectionFailureException("Unable to connect"));

            assertThatThrownBy(() -> service.isBlocked("juez.penal@example.test"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);

            assertThat(logAppender.list).hasSize(1);
            ILoggingEvent event = logAppender.list.get(0);

            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage())
                    .contains("Servicio de protección distribuida contra fuerza bruta no disponible")
                    .contains("RedisConnectionFailureException");
            assertThat(event.getThrowableProxy()).isNull();
        }

        @Test
        @DisplayName("Garantiza cero filtración de usernames, correos, claves Redis o mensajes crudos en logs y excepciones")
        @SuppressWarnings("unchecked")
        void neverLeaksSensitiveIdentifiersEmailsKeysOrRawMessages() {
            String sensitiveEmail = "magistrado.reservado@example.test";
            String fakeTokenSentinel = "TEST-JWT-SENTINEL-NOT-A-CREDENTIAL";
            String rawDriverMessage = "NOSCRIPT / ERR for key auth:attempts:" + sensitiveEmail
                    + " auth:blocked:" + sensitiveEmail + " secretToken=" + fakeTokenSentinel;

            RedisSystemException pollutedException =
                    new RedisSystemException(rawDriverMessage, new RedisException(rawDriverMessage));

            when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                    .thenThrow(pollutedException);

            Throwable thrown = null;
            try {
                service.recordFailedAttempt(sensitiveEmail);
            } catch (Throwable t) {
                thrown = t;
            }

            assertThat(thrown).isInstanceOf(DistributedProtectionUnavailableException.class);
            assertThat(thrown.getMessage())
                    .isNotBlank()
                    .doesNotContain("magistrado.reservado")
                    .doesNotContain("@example.test")
                    .doesNotContain("auth:attempts")
                    .doesNotContain("auth:blocked")
                    .doesNotContain(fakeTokenSentinel);
            assertThat(thrown.getCause()).isNull();

            assertThat(logAppender.list).hasSize(1);
            ILoggingEvent logEvent = logAppender.list.get(0);
            assertThat(logEvent.getFormattedMessage())
                    .contains("Servicio de protección distribuida contra fuerza bruta no disponible")
                    .contains("RedisSystemException")
                    .doesNotContain("magistrado.reservado")
                    .doesNotContain("@example.test")
                    .doesNotContain("auth:attempts")
                    .doesNotContain("auth:blocked")
                    .doesNotContain(fakeTokenSentinel);
            assertThat(logEvent.getThrowableProxy()).isNull();
        }

        @Test
        @DisplayName("DistributedProtectionUnavailableException soporta ambos constructores requeridos")
        void exceptionSupportsBothRequiredConstructors() {
            DistributedProtectionUnavailableException msgOnly =
                    new DistributedProtectionUnavailableException("Servicio no disponible");
            assertThat(msgOnly.getMessage()).isEqualTo("Servicio no disponible");
            assertThat(msgOnly.getCause()).isNull();

            RuntimeException cause = new RuntimeException("causa controlada");
            DistributedProtectionUnavailableException withCause =
                    new DistributedProtectionUnavailableException("Servicio no disponible", cause);
            assertThat(withCause.getMessage()).isEqualTo("Servicio no disponible");
            assertThat(withCause.getCause()).isSameAs(cause);
        }
    }

    // =========================================================================
    // 5. Método block y propagación de bloqueo a alias (TASK-ID-15 / H-ID11-02)
    // =========================================================================

    @Nested
    @DisplayName("5. Método block para propagación de bloqueo a alias (H-ID11-02)")
    class MetodoBlockTests {

        @Mock
        private ValueOperations<String, String> valueOperations;

        @Test
        @DisplayName("block establece clave auth:blocked con TTL y elimina auth:attempts")
        void blockSetsKeyWithTtlAndDeletesAttempts() {
            when(redisTemplate.opsForValue()).thenReturn(valueOperations);

            service.block("usuario.alias@example.test");

            verify(valueOperations).set("auth:blocked:usuario.alias@example.test", "1", Duration.ofSeconds(1800));
            verify(redisTemplate).delete("auth:attempts:usuario.alias@example.test");
        }

        @Test
        @DisplayName("block lanza DistributedProtectionUnavailableException si Redis falla")
        void blockFailsClosedOnRedisError() {
            when(redisTemplate.opsForValue()).thenReturn(valueOperations);
            doThrow(new RedisConnectionFailureException("Conn error"))
                    .when(valueOperations).set(anyString(), anyString(), any(Duration.class));

            assertThatThrownBy(() -> service.block("usuario.alias@example.test"))
                    .isInstanceOf(DistributedProtectionUnavailableException.class);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "\t", "\n  \r"})
        @DisplayName("block rechaza identificador nulo o en blanco")
        void blockRejectsNullOrBlankIdentifier(String invalidId) {
            assertThatThrownBy(() -> service.block(invalidId))
                    .isInstanceOf(IllegalArgumentException.class);
            verifyNoInteractions(redisTemplate);
        }
    }
}
