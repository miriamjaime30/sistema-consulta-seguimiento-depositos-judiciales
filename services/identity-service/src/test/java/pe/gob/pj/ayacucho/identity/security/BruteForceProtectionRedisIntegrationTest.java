package pe.gob.pj.ayacucho.identity.security;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.identity.config.BruteForceProperties;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba de integración contra una instancia real de Redis 7 mediante Testcontainers
 * para validar la ejecución real del script Lua {@code DefaultRedisScript<Long>} de
 * {@link BruteForceProtectionServiceImpl} (TASK-ID-10-R1, OBS-04).
 * <p>
 * Se ejecuta automáticamente cuando Docker está activo en el entorno y se omite de
 * forma controlada cuando Docker no está disponible ({@code disabledWithoutDocker = true}).
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("Pruebas de Integración Redis Real: BruteForceProtectionService Lua (Testcontainers)")
class BruteForceProtectionRedisIntegrationTest {

    @Container
    private static final GenericContainer<?> redis =
            new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redisTemplate;
    private BruteForceProtectionServiceImpl service;

    @BeforeAll
    static void initRedisClient() {
        RedisStandaloneConfiguration config =
                new RedisStandaloneConfiguration(redis.getHost(), redis.getMappedPort(6379));
        connectionFactory = new LettuceConnectionFactory(config);
        connectionFactory.afterPropertiesSet();

        redisTemplate = new StringRedisTemplate(connectionFactory);
        redisTemplate.afterPropertiesSet();
    }

    @AfterAll
    static void closeRedisClient() {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @BeforeEach
    void setUp() {
        if (connectionFactory != null) {
            try (var connection = connectionFactory.getConnection()) {
                connection.serverCommands().flushDb();
            }
        }
        BruteForceProperties props = new BruteForceProperties(); // max=5, window=15m (900s), lock=30m (1800s)
        service = new BruteForceProtectionServiceImpl(redisTemplate, props);
    }

    @Test
    @DisplayName("Ejecuta el script Lua real: incremento, conservación de TTL, transición atómica al bloqueo y eliminación del contador")
    void executesRealLuaScriptForCountingAndAtomicLocking() {
        String user = "Validador.Real@Example.Test";
        String attemptsKey = "auth:attempts:validador.real@example.test";
        String blockedKey = "auth:blocked:validador.real@example.test";

        // Intento 1: crea contador=1 con TTL de ventana (~900s)
        assertThat(service.recordFailedAttempt(user)).isFalse();
        assertThat(redisTemplate.opsForValue().get(attemptsKey)).isEqualTo("1");
        Long ttlAfterFirst = redisTemplate.getExpire(attemptsKey);
        assertThat(ttlAfterFirst).isNotNull().isBetween(1L, 900L);

        // Reducir artificialmente el TTL a 300s para comprobar que intentos intermedios lo conservan sin reiniciarlo
        redisTemplate.expire(attemptsKey, Duration.ofSeconds(300));

        // Intentos 2, 3 y 4: incrementan sin activar bloqueo y conservan el TTL <= 300s
        assertThat(service.recordFailedAttempt(user)).isFalse();
        assertThat(service.recordFailedAttempt(user)).isFalse();
        assertThat(service.recordFailedAttempt(user)).isFalse();
        assertThat(redisTemplate.opsForValue().get(attemptsKey)).isEqualTo("4");
        assertThat(redisTemplate.getExpire(attemptsKey)).isNotNull().isBetween(1L, 300L);
        assertThat(service.isBlocked(user)).isFalse();

        // Intento 5: activa bloqueo (TTL ~1800s) y elimina atómicamente el contador de intentos
        assertThat(service.recordFailedAttempt(user)).isTrue();
        assertThat(service.isBlocked(user)).isTrue();
        assertThat(redisTemplate.hasKey(attemptsKey)).isFalse();
        assertThat(redisTemplate.getExpire(blockedKey)).isNotNull().isBetween(1700L, 1800L);
    }

    @Test
    @DisplayName("Si el identificador ya está bloqueado en Redis, el script Lua no recrea el contador ni amplía el TTL del bloqueo")
    void doesNotRecreateCounterOrExtendExistingLockTtlInRealRedis() {
        String user = "bloqueado@example.test";
        String attemptsKey = "auth:attempts:bloqueado@example.test";
        String blockedKey = "auth:blocked:bloqueado@example.test";

        // Establecer bloqueo previo con TTL remanente corto (120 segundos)
        redisTemplate.opsForValue().set(blockedKey, "1", Duration.ofSeconds(120));

        assertThat(service.recordFailedAttempt(user)).isTrue();
        assertThat(redisTemplate.hasKey(attemptsKey)).isFalse();
        assertThat(redisTemplate.getExpire(blockedKey)).isNotNull().isBetween(1L, 120L);

        // resetAttempts tampoco elimina un bloqueo activo
        service.resetAttempts(user);
        assertThat(service.isBlocked(user)).isTrue();
    }

    @Test
    @DisplayName("Repara en Redis real una clave de intentos preexistente sin expiración (TTL = -1)")
    void repairsAttemptsKeyWithoutTtlInRealRedis() {
        String user = "huerfano@example.test";
        String attemptsKey = "auth:attempts:huerfano@example.test";

        // Crear clave sin TTL (TTL = -1)
        redisTemplate.opsForValue().set(attemptsKey, "2");
        assertThat(redisTemplate.getExpire(attemptsKey)).isEqualTo(-1L);

        assertThat(service.recordFailedAttempt(user)).isFalse();
        assertThat(redisTemplate.opsForValue().get(attemptsKey)).isEqualTo("3");
        assertThat(redisTemplate.getExpire(attemptsKey)).isNotNull().isBetween(1L, 900L);
    }

    @Test
    @DisplayName("checkNotBlockedAndResetAttempts en Redis real: elimina intentos cuando no hay bloqueo y respeta bloqueo activo sin borrar nada (H-ID11-01)")
    void checkNotBlockedAndResetAttemptsExecutesAtomicallyInRealRedis() {
        String user = "operador@example.test";
        String attemptsKey = "auth:attempts:operador@example.test";
        String blockedKey = "auth:blocked:operador@example.test";

        // 1. Con intentos previos y sin bloqueo -> elimina attemptsKey y retorna true
        assertThat(service.recordFailedAttempt(user)).isFalse();
        assertThat(service.recordFailedAttempt(user)).isFalse();
        assertThat(redisTemplate.hasKey(attemptsKey)).isTrue();

        assertThat(service.checkNotBlockedAndResetAttempts(user)).isTrue();
        assertThat(redisTemplate.hasKey(attemptsKey)).isFalse();
        assertThat(redisTemplate.hasKey(blockedKey)).isFalse();

        // 2. Con bloqueo activo (TTL corto 150s) y una clave de intentos simulada -> retorna false, no borra ninguna ni extiende TTL
        redisTemplate.opsForValue().set(blockedKey, "1", Duration.ofSeconds(150));
        redisTemplate.opsForValue().set(attemptsKey, "2", Duration.ofSeconds(300));

        assertThat(service.checkNotBlockedAndResetAttempts(user)).isFalse();
        assertThat(redisTemplate.hasKey(blockedKey)).isTrue();
        assertThat(redisTemplate.opsForValue().get(attemptsKey)).isEqualTo("2");
        assertThat(redisTemplate.getExpire(blockedKey)).isNotNull().isBetween(1L, 150L);
    }
}
