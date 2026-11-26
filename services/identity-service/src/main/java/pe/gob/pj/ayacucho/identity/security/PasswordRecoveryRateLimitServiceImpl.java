package pe.gob.pj.ayacucho.identity.security;

import io.lettuce.core.RedisException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import pe.gob.pj.ayacucho.identity.config.PasswordRecoveryProperties;
import pe.gob.pj.ayacucho.identity.exception.DistributedProtectionUnavailableException;
import pe.gob.pj.ayacucho.identity.exception.RecoveryRateLimitExceededException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Implementación distribuida en Redis con script Lua atómico y política Fail-Closed para limitar
 * solicitudes de recuperación y confirmación de restablecimiento de contraseña (RF-04).
 */
@Service
@EnableConfigurationProperties(PasswordRecoveryProperties.class)
public class PasswordRecoveryRateLimitServiceImpl implements PasswordRecoveryRateLimitService {

    private static final Logger log = LoggerFactory.getLogger(PasswordRecoveryRateLimitServiceImpl.class);

    static final String REQ_IP_KEY_PREFIX = "auth:recovery:req:ip:";
    static final String REQ_EMAIL_KEY_PREFIX = "auth:recovery:req:email:";
    static final String CONFIRM_IP_KEY_PREFIX = "auth:recovery:confirm:ip:";

    private static final String WINDOW_LIMIT_LUA = """
            local maxCount = tonumber(ARGV[1])
            local windowSeconds = tonumber(ARGV[2])

            local current = redis.call('INCR', KEYS[1])
            if current == 1 or redis.call('TTL', KEYS[1]) == -1 then
                redis.call('EXPIRE', KEYS[1], windowSeconds)
            end

            if current > maxCount then
                return 0
            end
            return 1
            """;

    private static final DefaultRedisScript<Long> WINDOW_LIMIT_SCRIPT =
            new DefaultRedisScript<>(WINDOW_LIMIT_LUA, Long.class);

    private static final String REDIS_UNAVAILABLE_MSG =
            "El servicio de recuperación de contraseña no se encuentra disponible temporalmente por indisponibilidad del control distribuido.";

    private final StringRedisTemplate redisTemplate;
    private final PasswordRecoveryProperties properties;

    public PasswordRecoveryRateLimitServiceImpl(
            StringRedisTemplate redisTemplate,
            PasswordRecoveryProperties properties) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate no puede ser nulo");
        this.properties = Objects.requireNonNull(properties, "properties no puede ser nulo");
    }

    @Override
    public void checkAndRecordRequest(String clientIp, String normalizedEmail) {
        long windowSeconds = Math.multiplyExact((long) properties.getWindowMinutes(), 60L);
        String ipKey = REQ_IP_KEY_PREFIX + sanitizeIp(clientIp);
        String emailKey = REQ_EMAIL_KEY_PREFIX + sha256Hex(normalizedEmail.trim().toLowerCase(Locale.ROOT));

        enforceLimit(ipKey, properties.getRequestMaxPerIp(), windowSeconds);
        enforceLimit(emailKey, properties.getRequestMaxPerEmail(), windowSeconds);
    }

    @Override
    public void checkAndRecordConfirm(String clientIp) {
        long windowSeconds = Math.multiplyExact((long) properties.getWindowMinutes(), 60L);
        String ipKey = CONFIRM_IP_KEY_PREFIX + sanitizeIp(clientIp);

        enforceLimit(ipKey, properties.getConfirmMaxPerIp(), windowSeconds);
    }

    private void enforceLimit(String key, int maxCount, long windowSeconds) {
        try {
            Long allowed = redisTemplate.execute(
                    WINDOW_LIMIT_SCRIPT,
                    List.of(key),
                    String.valueOf(maxCount),
                    String.valueOf(windowSeconds)
            );
            if (allowed == null || (allowed != 0L && allowed != 1L)) {
                log.error("Resultado anómalo en control distribuido de recuperación de contraseña");
                throw new DistributedProtectionUnavailableException(REDIS_UNAVAILABLE_MSG);
            }
            if (allowed == 0L) {
                throw new RecoveryRateLimitExceededException(
                        "Se superó el límite temporal de solicitudes de recuperación. Intente nuevamente más tarde.");
            }
        } catch (DataAccessException | RedisException ex) {
            log.error("Indisponibilidad de Redis en control anti-abuso de recuperación (tipo={})",
                    ex.getClass().getSimpleName());
            throw new DistributedProtectionUnavailableException(REDIS_UNAVAILABLE_MSG);
        }
    }

    private String sanitizeIp(String clientIp) {
        if (clientIp == null || clientIp.trim().isEmpty()) {
            return "unknown";
        }
        return clientIp.trim();
    }

    private String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo SHA-256 no disponible en la JVM", e);
        }
    }
}
