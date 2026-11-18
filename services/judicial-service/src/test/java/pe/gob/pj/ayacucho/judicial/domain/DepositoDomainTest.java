package pe.gob.pj.ayacucho.judicial.domain;

import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class DepositoDomainTest {

    @Test
    @DisplayName("Debe permitir transiciones lícitas de estados en el depósito judicial")
    void debePermitirTransicionesLicitaDeEstados() {
        DepositoJudicial dep = DepositoJudicial.builder()
            .numeroDeposito("DEP-2024-001")
            .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
            .build();

        // 1. PENDIENTE_PROVEIDO -> DISPONIBLE_COBRO
        dep.transicionarEstado(EstadoDeposito.DISPONIBLE_COBRO);
        assertEquals(EstadoDeposito.DISPONIBLE_COBRO, dep.getEstadoDeposito());

        // 2. DISPONIBLE_COBRO -> OBSERVADO
        dep.transicionarEstado(EstadoDeposito.OBSERVADO);
        assertEquals(EstadoDeposito.OBSERVADO, dep.getEstadoDeposito());

        // 3. OBSERVADO -> DISPONIBLE_COBRO
        dep.transicionarEstado(EstadoDeposito.DISPONIBLE_COBRO);
        assertEquals(EstadoDeposito.DISPONIBLE_COBRO, dep.getEstadoDeposito());

        // 4. DISPONIBLE_COBRO -> COBRADO_TOTAL (Terminal)
        dep.transicionarEstado(EstadoDeposito.COBRADO_TOTAL);
        assertEquals(EstadoDeposito.COBRADO_TOTAL, dep.getEstadoDeposito());
        assertTrue(dep.getEstadoDeposito().isTerminal());
    }

    @Test
    @DisplayName("Debe rechazar cualquier intento de transición desde un estado terminal como COBRADO_TOTAL")
    void debeRechazarTransicionDesdeEstadoTerminal() {
        DepositoJudicial dep = DepositoJudicial.builder()
            .numeroDeposito("DEP-2024-002")
            .estadoDeposito(EstadoDeposito.COBRADO_TOTAL)
            .build();

        assertThrows(IllegalStateException.class, () -> dep.transicionarEstado(EstadoDeposito.DISPONIBLE_COBRO));
        assertThrows(IllegalStateException.class, () -> dep.transicionarEstado(EstadoDeposito.OBSERVADO));
    }

    @Test
    @DisplayName("Debe desactivar correctamente la vigencia histórica en DepositoVersion")
    void debeDesactivarVigenciaEnVersion() {
        DepositoVersion ver = DepositoVersion.builder()
            .numeroDeposito("DEP-2024-001")
            .monto(new BigDecimal("1000.00"))
            .esVigente(true)
            .build();

        assertTrue(ver.isEsVigente());
        ver.desactivarVigencia();
        assertFalse(ver.isEsVigente());
    }
}
