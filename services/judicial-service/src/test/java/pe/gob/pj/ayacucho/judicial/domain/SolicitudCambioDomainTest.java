package pe.gob.pj.ayacucho.judicial.domain;

import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SolicitudCambioDomainTest {

    @Test
    @DisplayName("Debe resolver correctamente una solicitud de cambio a estado APROBADA")
    void debeResolverSolicitudAprobada() {
        SolicitudCambio sol = SolicitudCambio.builder()
            .tipoCambio(TipoCambio.ALTA_DEPOSITO)
            .idUsuarioRegistra(UUID.randomUUID())
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();

        UUID validador = UUID.randomUUID();
        sol.resolver(EstadoSolicitud.APROBADA, validador, "Conforme con proveído judicial");

        assertEquals(EstadoSolicitud.APROBADA, sol.getEstadoSolicitud());
        assertEquals(validador, sol.getIdUsuarioValida());
        assertNotNull(sol.getFechaValidacion());
        assertTrue(sol.getEstadoSolicitud().isTerminal());
    }

    @Test
    @DisplayName("Debe rechazar transiciones desde estados terminales de solicitud (APROBADA o RECHAZADA)")
    void debeRechazarTransicionDesdeTerminal() {
        SolicitudCambio solAprobada = SolicitudCambio.builder()
            .estadoSolicitud(EstadoSolicitud.APROBADA)
            .build();

        assertThrows(IllegalStateException.class, () ->
            solAprobada.resolver(EstadoSolicitud.OBSERVADA, UUID.randomUUID(), "Reintento indebido")
        );

        SolicitudCambio solRechazada = SolicitudCambio.builder()
            .estadoSolicitud(EstadoSolicitud.RECHAZADA)
            .build();

        assertThrows(IllegalStateException.class, () ->
            solRechazada.resolver(EstadoSolicitud.APROBADA, UUID.randomUUID(), "Reintento indebido")
        );
    }

    @Test
    @DisplayName("EstadoSolicitud no permite re-transición APROBADA->APROBADA, RECHAZADA->RECHAZADA ni mismo estado")
    void debeRechazarMismaTransicionYEstadosTerminales() {
        assertFalse(EstadoSolicitud.APROBADA.puedeTransicionarHacia(EstadoSolicitud.APROBADA));
        assertFalse(EstadoSolicitud.APROBADA.puedeTransicionarHacia(EstadoSolicitud.RECHAZADA));
        assertFalse(EstadoSolicitud.APROBADA.puedeTransicionarHacia(EstadoSolicitud.PENDIENTE));
        assertFalse(EstadoSolicitud.RECHAZADA.puedeTransicionarHacia(EstadoSolicitud.RECHAZADA));
        assertFalse(EstadoSolicitud.PENDIENTE.puedeTransicionarHacia(EstadoSolicitud.PENDIENTE));
        assertFalse(EstadoSolicitud.PENDIENTE.puedeTransicionarHacia(null));

        assertTrue(EstadoSolicitud.PENDIENTE.puedeTransicionarHacia(EstadoSolicitud.APROBADA));
        assertTrue(EstadoSolicitud.PENDIENTE.puedeTransicionarHacia(EstadoSolicitud.OBSERVADA));
        assertTrue(EstadoSolicitud.PENDIENTE.puedeTransicionarHacia(EstadoSolicitud.RECHAZADA));
        assertTrue(EstadoSolicitud.OBSERVADA.puedeTransicionarHacia(EstadoSolicitud.PENDIENTE));
        assertTrue(EstadoSolicitud.OBSERVADA.puedeTransicionarHacia(EstadoSolicitud.RECHAZADA));

        SolicitudCambio solAprobada = SolicitudCambio.builder()
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .estadoSolicitud(EstadoSolicitud.APROBADA)
            .build();
        assertThrows(IllegalStateException.class, () ->
            solAprobada.resolver(EstadoSolicitud.APROBADA, UUID.randomUUID(), "Doble aprobación")
        );
    }
}
