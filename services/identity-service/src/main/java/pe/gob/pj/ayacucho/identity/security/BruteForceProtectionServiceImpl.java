package pe.gob.pj.ayacucho.identity.security;

import io.lettuce.core.RedisException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import pe.gob.pj.ayacucho.identity.config.BruteForceProperties;
import pe.gob.pj.ayacucho.identity.exception.DistributedProtectionUnavailableException;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Implementación distribuida de {@link BruteForceProtectionService} respaldada por Redis
 * con cliente Lettuce, ejecución atómica mediante script Lua y política estricta
 * <em>Fail-Closed</em> (TASK-ID-10, TASK-ID-10-R1, OBS-04, CA-01.3, CA-01.4).
 * <p>
 * Garantías técnicas y de seguridad:
 * <ul>
 *   <li>Atomicidad en servidor Redis: {@code recordFailedAttempt} ejecuta un único script Lua
 *       ({@link DefaultRedisScript}) que coordina de forma indivisible la verificación de bloqueo
 *       previo, {@code INCR}, la fijación o reparación de {@code EXPIRE}, la creación del bloqueo
 *       ({@code SET ... EX}) y la eliminación del contador ({@code DEL}).</li>
 *   <li>Sin estructuras locales en memoria ({@code ConcurrentHashMap} ni similares): toda coordinación
 *       reside en Redis para mantener consistencia entre múltiples instancias.</li>
 *   <li>Sin operaciones Redis en el constructor, preservando el arranque perezoso y la reconexión
 *       automática nativa de Lettuce cuando Redis se restablece (CA-01.4.5).</li>
 *   <li>Captura acotada exclusivamente a fallos de infraestructura Redis ({@link DataAccessException}
 *       y {@link RedisException}), sin ocultar errores de programación.</li>
 *   <li>Sanitización estricta de logs y excepciones (RNF-SEC-06): nunca se registran ni propagan
 *       identificadores de usuario, correos, claves Redis, mensajes crudos ni trazas sensibles.</li>
 * </ul>
 */
@Service
@EnableConfigurationProperties(BruteForceProperties.class)
public class BruteForceProtectionServiceImpl implements BruteForceProtectionService {

    private static final Logger log = LoggerFactory.getLogger(BruteForceProtectionServiceImpl.class);

    static final String ATTEMPTS_KEY_PREFIX = "auth:attempts:";
    static final String BLOCKED_KEY_PREFIX = "auth:blocked:";

    static final String LOG_ALERT_MESSAGE = "Servicio de protección distribuida contra fuerza bruta no disponible";
    static final String SANITIZED_EXCEPTION_MESSAGE =
            "El servicio de autenticación no se encuentra disponible temporalmente debido a indisponibilidad del servicio de protección distribuida.";

    static final String RECORD_ATTEMPT_LUA = """
            local maxAttempts = tonumber(ARGV[1])
            local windowSeconds = tonumber(ARGV[2])
            local lockSeconds = tonumber(ARGV[3])

            -- Si ya existe un bloqueo, no crear ni incrementar otro contador.
            if redis.call('EXISTS', KEYS[2]) == 1 then
                return maxAttempts
            end

            -- Incremento atómico.
            local current = redis.call('INCR', KEYS[1])

            -- Activación atómica del bloqueo y eliminación del contador.
            if current >= maxAttempts then
                redis.call('SET', KEYS[2], '1', 'EX', lockSeconds)
                redis.call('DEL', KEYS[1])
                return current
            end

            -- La primera operación establece la ventana.
            -- También repara una clave existente sin TTL.
            if current == 1 or redis.call('TTL', KEYS[1]) == -1 then
                redis.call('EXPIRE', KEYS[1], windowSeconds)
            end

            return current
            """;

    static final DefaultRedisScript<Long> RECORD_ATTEMPT_SCRIPT =
            new DefaultRedisScript<>(RECORD_ATTEMPT_LUA, Long.class);

    static final String CHECK_AND_RESET_LUA = """
            if redis.call('EXISTS', KEYS[2]) == 1 then
                return 0
            end
            redis.call('DEL', KEYS[1])
            return 1
            """;

    static final DefaultRedisScript<Long> CHECK_AND_RESET_SCRIPT =
            new DefaultRedisScript<>(CHECK_AND_RESET_LUA, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final BruteForceProperties properties;

    public BruteForceProtectionServiceImpl(
            StringRedisTemplate redisTemplate,
            BruteForceProperties properties) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate no puede ser nulo");
        this.properties = Objects.requireNonNull(properties, "properties no puede ser nulo");
    }

    @Override
    public boolean isBlocked(String identifier) {
        String normalizedId = normalizeIdentifier(identifier);
        validateConfiguration();
        String blockedKey = BLOCKED_KEY_PREFIX + normalizedId;

        try {
            Boolean exists = redisTemplate.hasKey(blockedKey);
            if (exists == null) {
                throw failClosedOnNullResult();
            }
            return exists;
        } catch (DataAccessException | RedisException ex) {
            throw handleRedisFailure(ex);
        }
    }

    @Override
    public boolean recordFailedAttempt(String identifier) {
        String normalizedId = normalizeIdentifier(identifier);
        validateConfiguration();

        int maxAttempts = properties.getMaxAttempts();
        long windowSeconds = Math.multiplyExact((long) properties.getWindowMinutes(), 60L);
        long lockSeconds = Math.multiplyExact((long) properties.getLockDurationMinutes(), 60L);

        String attemptsKey = ATTEMPTS_KEY_PREFIX + normalizedId;
        String blockedKey = BLOCKED_KEY_PREFIX + normalizedId;

        try {
            Long current = redisTemplate.execute(
                    RECORD_ATTEMPT_SCRIPT,
                    List.of(attemptsKey, blockedKey),
                    String.valueOf(maxAttempts),
                    String.valueOf(windowSeconds),
                    String.valueOf(lockSeconds)
            );

            if (current == null || current <= 0L) {
                throw failClosedOnNullResult();
            }

            return current >= maxAttempts;
        } catch (DataAccessException | RedisException ex) {
            throw handleRedisFailure(ex);
        }
    }

    @Override
    public void resetAttempts(String identifier) {
        String normalizedId = normalizeIdentifier(identifier);
        validateConfiguration();
        String attemptsKey = ATTEMPTS_KEY_PREFIX + normalizedId;

        try {
            Boolean deleted = redisTemplate.delete(attemptsKey);
            if (deleted == null) {
                throw failClosedOnNullResult();
            }
        } catch (DataAccessException | RedisException ex) {
            throw handleRedisFailure(ex);
        }
    }

    @Override
    public boolean checkNotBlockedAndResetAttempts(String identifier) {
        String normalizedId = normalizeIdentifier(identifier);
        validateConfiguration();

        String attemptsKey = ATTEMPTS_KEY_PREFIX + normalizedId;
        String blockedKey = BLOCKED_KEY_PREFIX + normalizedId;

        try {
            Long result = redisTemplate.execute(
                    CHECK_AND_RESET_SCRIPT,
                    List.of(attemptsKey, blockedKey)
            );

            if (result == null || (result != 0L && result != 1L)) {
                throw failClosedOnNullResult();
            }

            return result == 1L;
        } catch (DataAccessException | RedisException ex) {
            throw handleRedisFailure(ex);
        }
    }

    @Override
    public void block(String identifier) {
        String normalizedId = normalizeIdentifier(identifier);
        validateConfiguration();

        String blockedKey = BLOCKED_KEY_PREFIX + normalizedId;
        String attemptsKey = ATTEMPTS_KEY_PREFIX + normalizedId;
        long lockSeconds = Math.multiplyExact((long) properties.getLockDurationMinutes(), 60L);

        try {
            redisTemplate.opsForValue().set(blockedKey, "1", Duration.ofSeconds(lockSeconds));
            redisTemplate.delete(attemptsKey);
        } catch (DataAccessException | RedisException ex) {
            throw handleRedisFailure(ex);
        }
    }

    private String normalizeIdentifier(String identifier) {
        if (identifier == null || identifier.trim().isEmpty()) {
            throw new IllegalArgumentException("El identificador de autenticación no puede ser nulo ni estar vacío");
        }
        return identifier.trim().toLowerCase(Locale.ROOT);
    }

    private void validateConfiguration() {
        if (properties.getMaxAttempts() < 1
                || properties.getWindowMinutes() < 1
                || properties.getLockDurationMinutes() < 1) {
            throw new IllegalStateException(
                    "Configuración inválida de protección contra fuerza bruta: los umbrales y duraciones deben ser mayores o iguales a 1"
            );
        }
    }

    private DistributedProtectionUnavailableException handleRedisFailure(RuntimeException ex) {
        log.error("{} (tipo={})", LOG_ALERT_MESSAGE, ex.getClass().getSimpleName());
        return new DistributedProtectionUnavailableException(SANITIZED_EXCEPTION_MESSAGE);
    }

    private DistributedProtectionUnavailableException failClosedOnNullResult() {
        log.error("{} (tipo=NullRedisResult)", LOG_ALERT_MESSAGE);
        return new DistributedProtectionUnavailableException(SANITIZED_EXCEPTION_MESSAGE);
    }
}
