package pe.gob.pj.ayacucho.judicial.shared.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class FullJitterBackoffTest {

    private final FullJitterBackoff backoff = new FullJitterBackoff();

    @Test
    @DisplayName("Intento 0 o negativo debe retornar 0 milisegundos de espera (inmediato)")
    void intentoCeroEsInmediato() {
        assertEquals(0L, backoff.calcularEsperaMilisegundos(0));
        assertEquals(0L, backoff.calcularEsperaMilisegundos(-1));
    }

    @Test
    @DisplayName("Para n=1 a 5 el retardo debe ser estrictamente >= 0 y <= min(300s, 5s * 2^n)")
    void validaLimitesExponencialesTruncados() {
        // n=1: min(300, 5 * 2) = 10s = 10,000ms
        for (int i = 0; i < 50; i++) {
            long waitMs = backoff.calcularEsperaMilisegundos(1);
            assertTrue(waitMs >= 0 && waitMs <= 10_000L, "Para n=1 debe estar en [0, 10000ms], fue: " + waitMs);
        }

        // n=2: min(300, 5 * 4) = 20s = 20,000ms
        for (int i = 0; i < 50; i++) {
            long waitMs = backoff.calcularEsperaMilisegundos(2);
            assertTrue(waitMs >= 0 && waitMs <= 20_000L, "Para n=2 debe estar en [0, 20000ms], fue: " + waitMs);
        }

        // n=3: min(300, 5 * 8) = 40s = 40,000ms
        for (int i = 0; i < 50; i++) {
            long waitMs = backoff.calcularEsperaMilisegundos(3);
            assertTrue(waitMs >= 0 && waitMs <= 40_000L, "Para n=3 debe estar en [0, 40000ms], fue: " + waitMs);
        }

        // n=4: min(300, 5 * 16) = 80s = 80,000ms
        for (int i = 0; i < 50; i++) {
            long waitMs = backoff.calcularEsperaMilisegundos(4);
            assertTrue(waitMs >= 0 && waitMs <= 80_000L, "Para n=4 debe estar en [0, 80000ms], fue: " + waitMs);
        }

        // n=5: min(300, 5 * 32) = 160s = 160,000ms
        for (int i = 0; i < 50; i++) {
            long waitMs = backoff.calcularEsperaMilisegundos(5);
            assertTrue(waitMs >= 0 && waitMs <= 160_000L, "Para n=5 debe estar en [0, 160000ms], fue: " + waitMs);
        }

        // n=10: truncado a 300s = 300,000ms
        for (int i = 0; i < 50; i++) {
            long waitMs = backoff.calcularEsperaMilisegundos(10);
            assertTrue(waitMs >= 0 && waitMs <= 300_000L, "Debe truncarse a 300s, fue: " + waitMs);
        }
    }

    @Test
    @DisplayName("Semántica R2: Exactamente 4 reintentos programados (n=1 a 4) antes del 5to fallo terminal")
    void validaSemanticaR2CuatroReintentos() {
        assertEquals(4, FullJitterBackoff.MAX_REINTENTOS_ADICIONALES, "Deben permitirse exactamente 4 reintentos");
        assertEquals(5, FullJitterBackoff.MAX_INTENTOS_TOTALES, "Deben permitirse exactamente 5 intentos totales");

        // Reintento 1: n=1 -> [0, 10s]
        for (int i = 0; i < 20; i++) {
            long wait = backoff.calcularEsperaMilisegundos(1);
            assertTrue(wait >= 0 && wait <= 10_000L);
        }
        // Reintento 2: n=2 -> [0, 20s]
        for (int i = 0; i < 20; i++) {
            long wait = backoff.calcularEsperaMilisegundos(2);
            assertTrue(wait >= 0 && wait <= 20_000L);
        }
        // Reintento 3: n=3 -> [0, 40s]
        for (int i = 0; i < 20; i++) {
            long wait = backoff.calcularEsperaMilisegundos(3);
            assertTrue(wait >= 0 && wait <= 40_000L);
        }
        // Reintento 4: n=4 -> [0, 80s]
        for (int i = 0; i < 20; i++) {
            long wait = backoff.calcularEsperaMilisegundos(4);
            assertTrue(wait >= 0 && wait <= 80_000L);
        }
    }

    @Test
    @DisplayName("calcularProximoIntento debe sumar el retardo a la hora base")
    void validaCalculoProximoIntento() {
        Instant base = Instant.parse("2026-11-18T10:00:00Z");
        Instant proximo = backoff.calcularProximoIntento(2, base);

        assertNotNull(proximo);
        assertTrue(!proximo.isBefore(base));
        assertTrue(proximo.toEpochMilli() <= base.toEpochMilli() + 20_000L);
    }
}
