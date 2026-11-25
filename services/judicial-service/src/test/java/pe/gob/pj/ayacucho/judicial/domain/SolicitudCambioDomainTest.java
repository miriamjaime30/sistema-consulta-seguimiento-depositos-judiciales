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

    @Test
    @DisplayName("Subsanación de solicitud OBSERVADA vuelve a PENDIENTE, incrementa ronda y preserva observadores y motivo previo")
    void debeSubsanarYPreservarHistorialObservadores() {
        UUID registrador = UUID.randomUUID();
        UUID validador1 = UUID.randomUUID();
        UUID validador2 = UUID.randomUUID();

        SolicitudCambio sol = SolicitudCambio.builder()
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .idUsuarioRegistra(registrador)
            .datosPropuestos("{\"motivo\":\"Resolución inicial\"}")
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();

        sol.resolver(EstadoSolicitud.OBSERVADA, validador1, "Falta firma");
        assertEquals(EstadoSolicitud.OBSERVADA, sol.getEstadoSolicitud());
        assertEquals(validador1, sol.getIdUsuarioObserva());
        assertEquals("Falta firma", sol.getMotivoObservacion());
        assertTrue(sol.fueObservadaPor(validador1));

        sol.subsanarYReenviar(registrador, "Se adjunta firma digital", "a".repeat(64));
        assertEquals(EstadoSolicitud.PENDIENTE, sol.getEstadoSolicitud());
        assertEquals(2, sol.getRondaRevision());
        assertEquals("Falta firma", sol.getMotivoObservacion());
        assertEquals("Se adjunta firma digital", sol.getRespuestaSubsanacion());
        assertTrue(sol.fueObservadaPor(validador1));

        // Segunda observación por validador2 conserva ambos observadores
        sol.resolver(EstadoSolicitud.OBSERVADA, validador2, "Falta fecha en proveído");
        assertTrue(sol.fueObservadaPor(validador1));
        assertTrue(sol.fueObservadaPor(validador2));
        assertEquals(2, sol.obtenerObservadoresUuids().size());

        // No permite subsanar si no está OBSERVADA
        sol.subsanarYReenviar(registrador, "Fecha corregida", null);
        assertThrows(IllegalStateException.class, () ->
            sol.subsanarYReenviar(registrador, "Reintento directo en PENDIENTE", null)
        );
    }

    @Test
    @DisplayName("H3: Domain subsanarYReenviar normaliza hash SHA-256 a minúsculas")
    void debeNormalizarHashSha256AMinusculas() {
        UUID registrador = UUID.randomUUID();
        SolicitudCambio sol = SolicitudCambio.builder()
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .idUsuarioRegistra(registrador)
            .estadoSolicitud(EstadoSolicitud.OBSERVADA)
            .build();

        String hashMayusculas = "A1B2C3D4E5F67890".repeat(4);
        sol.subsanarYReenviar(registrador, "Respuesta", hashMayusculas);

        assertEquals(hashMayusculas.toLowerCase(), sol.getDocumentoSubsanacionHashSha256());
    }
}
