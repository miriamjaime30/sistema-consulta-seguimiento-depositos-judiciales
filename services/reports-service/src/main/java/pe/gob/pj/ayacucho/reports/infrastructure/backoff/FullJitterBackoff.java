package pe.gob.pj.ayacucho.reports.infrastructure.backoff;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Calculador de reintentos Full Jitter canónico (Brooker, AWS Research) para reports-service.
 * Fórmula: t_wait = Uniform(0, min(300 s, 5 s * 2^n))
 *
 * Contrato invariable TASK-JUD-06-E-03-DESIGN-03:
 * - 5 intentos totales (1 inicial + 4 reintentos).
 * - Intento 1: Inmediato (0 s).
 * - Reintento 1 (n=0): Uniform(0, 5 s).
 * - Reintento 2 (n=1): Uniform(0, 10 s).
 * - Reintento 3 (n=2): Uniform(0, 20 s).
 * - Reintento 4 (n=3): Uniform(0, 40 s).
 * - Reintento 5 (n=4): Agotado / Terminal a DLQ.
 */
@Component
public class FullJitterBackoff {

    public static final long BASE_SEGUNDOS = 5L;
    public static final long MAX_SEGUNDOS = 300L;
    public static final int MAX_INTENTOS_TOTALES = 5;
    public static final int MAX_REINTENTOS_ADICIONALES = 4;

    /**
     * Calcula el retardo aleatorio uniforme en milisegundos para el reintento n-ésimo (0 a 3).
     *
     * @param retryIndex Índice del reintento (0 para el 1er reintento, 1 para el 2do, etc.).
     * @return Retardo aleatorio uniforme entre 0 y el techo exponencial.
     */
    public long calcularEsperaMilisegundos(int retryIndex) {
        if (retryIndex < 0) {
            return 0L;
        }
        if (retryIndex >= MAX_REINTENTOS_ADICIONALES) {
            throw new IllegalArgumentException("Límite de reintentos excedido: " + retryIndex);
        }

        long potencia = 1L << Math.min(retryIndex, 30);
        long techoSegundos = Math.min(MAX_SEGUNDOS, BASE_SEGUNDOS * potencia);
        long techoMilisegundos = techoSegundos * 1000L;

        return ThreadLocalRandom.current().nextLong(techoMilisegundos + 1L);
    }

    /**
     * Calcula la fecha/hora del próximo intento aplicando Full Jitter a una fecha base.
     */
    public OffsetDateTime calcularProximoIntento(int retryIndex, OffsetDateTime base) {
        long esperaMs = calcularEsperaMilisegundos(retryIndex);
        return base.plus(Duration.ofMillis(esperaMs));
    }
}
