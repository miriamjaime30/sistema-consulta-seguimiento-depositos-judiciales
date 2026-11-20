package pe.gob.pj.ayacucho.reports.infrastructure.backoff;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Pruebas Unitarias de FullJitterBackoff (Fórmula Brooker AWS)")
class FullJitterBackoffTest {

    private FullJitterBackoff backoff;

    @BeforeEach
    void setUp() {
        this.backoff = new FullJitterBackoff();
    }

    @Test
    @DisplayName("Reintento 1 (n=0): Espera debe estar acotada uniformemente entre [0, 5000 ms]")
    void testReintento1_n0_rango5s() {
        for (int i = 0; i < 200; i++) {
            long delay = backoff.calcularEsperaMilisegundos(0);
            assertThat(delay)
                    .as("El retardo para n=0 debe estar entre 0 y 5000 ms")
                    .isGreaterThanOrEqualTo(0L)
                    .isLessThanOrEqualTo(5000L);
        }
    }

    @Test
    @DisplayName("Reintento 2 (n=1): Espera debe estar acotada uniformemente entre [0, 10000 ms]")
    void testReintento2_n1_rango10s() {
        for (int i = 0; i < 200; i++) {
            long delay = backoff.calcularEsperaMilisegundos(1);
            assertThat(delay)
                    .as("El retardo para n=1 debe estar entre 0 y 10000 ms")
                    .isGreaterThanOrEqualTo(0L)
                    .isLessThanOrEqualTo(10000L);
        }
    }

    @Test
    @DisplayName("Reintento 3 (n=2): Espera debe estar acotada uniformemente entre [0, 20000 ms]")
    void testReintento3_n2_rango20s() {
        for (int i = 0; i < 200; i++) {
            long delay = backoff.calcularEsperaMilisegundos(2);
            assertThat(delay)
                    .as("El retardo para n=2 debe estar entre 0 y 20000 ms")
                    .isGreaterThanOrEqualTo(0L)
                    .isLessThanOrEqualTo(20000L);
        }
    }

    @Test
    @DisplayName("Reintento 4 (n=3): Espera debe estar acotada uniformemente entre [0, 40000 ms]")
    void testReintento4_n3_rango40s() {
        for (int i = 0; i < 200; i++) {
            long delay = backoff.calcularEsperaMilisegundos(3);
            assertThat(delay)
                    .as("El retardo para n=3 debe estar entre 0 y 40000 ms")
                    .isGreaterThanOrEqualTo(0L)
                    .isLessThanOrEqualTo(40000L);
        }
    }

    @Test
    @DisplayName("Reintento 5 o superior (n>=4): Debe fallar con IllegalArgumentException por límite de reintentos")
    void testReintento5_n4_lanzaExcepcion() {
        assertThatThrownBy(() -> backoff.calcularEsperaMilisegundos(4))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Límite de reintentos excedido: 4");

        assertThatThrownBy(() -> backoff.calcularEsperaMilisegundos(5))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Límite de reintentos excedido: 5");
    }

    @Test
    @DisplayName("Índice de reintento negativo retorna retardo 0")
    void testIndiceNegativoRetornaCero() {
        assertThat(backoff.calcularEsperaMilisegundos(-1)).isEqualTo(0L);
    }

    @Test
    @DisplayName("calcularProximoIntento añade correctamente la duración aleatoria a la fecha base")
    void testCalcularProximoIntento() {
        OffsetDateTime base = OffsetDateTime.of(2026, 11, 20, 10, 0, 0, 0, ZoneOffset.UTC);
        for (int i = 0; i < 50; i++) {
            OffsetDateTime proximo = backoff.calcularProximoIntento(0, base);
            assertThat(proximo).isAfterOrEqualTo(base);
            assertThat(proximo).isBeforeOrEqualTo(base.plusSeconds(5).plusNanos(999_999_999));
        }
    }

    @Test
    @DisplayName("Distribución no degenerada: no genera valores idénticos consecutivos en 100 iteraciones")
    void testDistribucionNoDegenerada() {
        long prev = backoff.calcularEsperaMilisegundos(1);
        boolean foundDifferent = false;
        for (int i = 0; i < 100; i++) {
            long current = backoff.calcularEsperaMilisegundos(1);
            if (current != prev) {
                foundDifferent = true;
                break;
            }
            prev = current;
        }
        assertThat(foundDifferent)
                .as("Full Jitter no debe generar valores idénticos de manera determinista")
                .isTrue();
    }
}
