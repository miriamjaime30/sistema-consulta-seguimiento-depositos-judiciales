package pe.gob.pj.ayacucho.judicial.shared.service;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Calculador de reintentos basado en Full Jitter canónico (Brooker, AWS Research).
 * Fórmula: t_wait = Uniforme(0, min(300 s, 5 s * 2^n))
 *
 * Semántica aprobada en TASK-JUD-04-R2:
 * - Intento 1: Inmediato (n=0, espera 0s).
 * - Fallo 1: Primer reintento programado (n=1, espera U(0, 10s)).
 * - Fallo 2: Segundo reintento programado (n=2, espera U(0, 20s)).
 * - Fallo 3: Tercer reintento programado (n=3, espera U(0, 40s)).
 * - Fallo 4: Cuarto reintento programado (n=4, espera U(0, 80s)).
 * - Fallo 5: Transición terminal a FALLIDO (se agotan los 5 intentos totales = 1 inicial + 4 reintentos).
 */
@Component
public class FullJitterBackoff {

    public static final long BASE_SEGUNDOS = 5L;
    public static final long MAX_SEGUNDOS = 300L;
    public static final int MAX_REINTENTOS_ADICIONALES = 4; // 4 reintentos adicionales tras intento inicial
    public static final int MAX_INTENTOS_TOTALES = 5;       // 5 intentos totales (techo terminal)

    /**
     * Calcula los milisegundos de espera para el intento n-ésimo aplicando Full Jitter sin sesgo.
     *
     * @param intento Número de reintento confirmado (1 a 5).
     * @return Retardo aleatorio en milisegundos distribuido uniformemente entre 0 y el techo exponencial.
     */
    public long calcularEsperaMilisegundos(int intento) {
        if (intento <= 0) {
            return 0L;
        }
        // Techo exponencial truncado a MAX_SEGUNDOS
        // Para n=1: 5 * 2^1 = 10s. Para n=2: 20s. Para n=3: 40s. Para n=4: 80s. Para n=5: 160s.
        long potencia = 1L << Math.min(intento, 30);
        long techoSegundos = Math.min(MAX_SEGUNDOS, BASE_SEGUNDOS * potencia);
        long techoMilisegundos = techoSegundos * 1000L;

        // Distribución uniforme pura: U(0, techoMilisegundos)
        return ThreadLocalRandom.current().nextLong(techoMilisegundos + 1L);
    }

    /**
     * Calcula el instante del próximo intento sumando el retardo con Full Jitter a la hora base.
     */
    public Instant calcularProximoIntento(int intento, Instant base) {
        long esperaMs = calcularEsperaMilisegundos(intento);
        return base.plus(Duration.ofMillis(esperaMs));
    }
}
