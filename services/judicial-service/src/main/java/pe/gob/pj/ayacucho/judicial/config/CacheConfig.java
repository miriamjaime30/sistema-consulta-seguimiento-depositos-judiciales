package pe.gob.pj.ayacucho.judicial.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.cache.RedisCacheManagerBuilderCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ExpedienteResponse;

/**
 * Caché de lectura (patrón Cache-Aside) para consultas de expedientes.
 *
 * <p>Flujo: la consulta busca primero en la caché; si no está (miss), lee PostgreSQL y guarda el
 * resultado con un TTL. Al actualizar un expediente se invalidan sus entradas (ver
 * {@code ExpedienteService}). El tipo de caché se elige con {@code spring.cache.type}:
 * {@code redis} en el despliegue y {@code simple} (memoria) por defecto en desarrollo y pruebas.
 *
 * <p>La caché es una optimización, no una dependencia: si Redis falla, {@link #errorHandler()}
 * registra el error y la consulta continúa contra la base de datos.
 */
@Configuration
@EnableCaching
public class CacheConfig implements CachingConfigurer {

    public static final String CACHE_EXPEDIENTE_POR_ID = "expedientes-por-id";
    public static final String CACHE_EXPEDIENTE_POR_NUMERO = "expedientes-por-numero";

    private static final Logger log = LoggerFactory.getLogger(CacheConfig.class);

    /**
     * Configuración específica de Redis: prefijo de claves por servicio, TTL y serialización JSON
     * tipada del DTO (sin "default typing" polimórfico, que permitiría deserializar clases arbitrarias).
     */
    @Bean
    @ConditionalOnProperty(name = "spring.cache.type", havingValue = "redis")
    RedisCacheManagerBuilderCustomizer judicialRedisCacheCustomizer(
            @Value("${app.cache.ttl-expedientes:PT10M}") Duration ttlExpedientes) {
        Jackson2JsonRedisSerializer<ExpedienteResponse> serializer = serializadorExpediente();

        RedisCacheConfiguration expedientes = RedisCacheConfiguration.defaultCacheConfig()
            .prefixCacheNameWith("scs:judicial:")
            .entryTtl(ttlExpedientes)
            .disableCachingNullValues()
            .serializeKeysWith(SerializationPair.fromSerializer(new StringRedisSerializer()))
            .serializeValuesWith(SerializationPair.fromSerializer(serializer));

        // transactionAware: las invalidaciones dentro de una transacción se aplican tras el COMMIT,
        // así una lectura concurrente no vuelve a guardar el valor anterior.
        return builder -> builder
            .transactionAware()
            .enableStatistics()
            .withCacheConfiguration(CACHE_EXPEDIENTE_POR_ID, expedientes)
            .withCacheConfiguration(CACHE_EXPEDIENTE_POR_NUMERO, expedientes);
    }

    /** Serializador JSON del DTO cacheado (fechas ISO-8601, sin información de tipo en el JSON). */
    static Jackson2JsonRedisSerializer<ExpedienteResponse> serializadorExpediente() {
        ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return new Jackson2JsonRedisSerializer<>(mapper, ExpedienteResponse.class);
    }

    @Override
    public CacheErrorHandler errorHandler() {
        return new CacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException e, Cache cache, Object key) {
                log.warn("Caché '{}' no disponible al leer; se consulta la base de datos: {}", cache.getName(), e.toString());
            }

            @Override
            public void handleCachePutError(RuntimeException e, Cache cache, Object key, Object value) {
                log.warn("Caché '{}' no disponible al guardar: {}", cache.getName(), e.toString());
            }

            @Override
            public void handleCacheEvictError(RuntimeException e, Cache cache, Object key) {
                log.error("No se pudo invalidar la caché '{}' (la entrada expirará por TTL): {}", cache.getName(), e.toString());
            }

            @Override
            public void handleCacheClearError(RuntimeException e, Cache cache) {
                log.error("No se pudo vaciar la caché '{}' (las entradas expirarán por TTL): {}", cache.getName(), e.toString());
            }
        };
    }
}
