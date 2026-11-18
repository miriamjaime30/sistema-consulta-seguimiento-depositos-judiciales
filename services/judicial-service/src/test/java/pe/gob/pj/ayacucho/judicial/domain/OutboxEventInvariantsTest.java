package pe.gob.pj.ayacucho.judicial.domain;

import pe.gob.pj.ayacucho.judicial.shared.domain.EstadoPublicacion;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutboxEventInvariantsTest {

    @Test
    @DisplayName("Debe validar que un evento PENDIENTE cumpla con ausencia de lease y presencia de próximo intento")
    void debeValidarInvariantePendiente() {
        OutboxEvent eventoValido = OutboxEvent.builder()
            .estadoPublicacion(EstadoPublicacion.PENDIENTE)
            .reintentos(0)
            .maxReintentos(5)
            .proximoIntentoEn(Instant.now())
            .build();
        assertTrue(eventoValido.cumpleInvariantesEstructurales());

        // Inválido si tiene token_lease residual
        OutboxEvent eventoInvalido = OutboxEvent.builder()
            .estadoPublicacion(EstadoPublicacion.PENDIENTE)
            .tokenLease(UUID.randomUUID())
            .reintentos(0)
            .maxReintentos(5)
            .proximoIntentoEn(Instant.now())
            .build();
        assertFalse(eventoInvalido.cumpleInvariantesEstructurales());
    }

    @Test
    @DisplayName("Debe validar que un evento EN_PROCESO tenga token de lease, worker y vencimiento presentes")
    void debeValidarInvarianteEnProceso() {
        OutboxEvent eventoValido = OutboxEvent.builder()
            .estadoPublicacion(EstadoPublicacion.EN_PROCESO)
            .tokenLease(UUID.randomUUID())
            .reservadoPor("worker-1")
            .bloqueadoHasta(Instant.now().plusSeconds(60))
            .reintentos(1)
            .maxReintentos(5)
            .build();
        assertTrue(eventoValido.cumpleInvariantesEstructurales());

        // Inválido si carece de token de lease
        OutboxEvent eventoInvalido = OutboxEvent.builder()
            .estadoPublicacion(EstadoPublicacion.EN_PROCESO)
            .reservadoPor("worker-1")
            .bloqueadoHasta(Instant.now().plusSeconds(60))
            .reintentos(1)
            .maxReintentos(5)
            .build();
        assertFalse(eventoInvalido.cumpleInvariantesEstructurales());
    }

    @Test
    @DisplayName("Debe rechazar tuplas donde los reintentos excedan max_reintentos o sean negativos")
    void debeRechazarReintentosIlegales() {
        OutboxEvent exceso = OutboxEvent.builder()
            .estadoPublicacion(EstadoPublicacion.PENDIENTE)
            .reintentos(6)
            .maxReintentos(5)
            .proximoIntentoEn(Instant.now())
            .build();
        assertFalse(exceso.cumpleInvariantesEstructurales());

        OutboxEvent negativo = OutboxEvent.builder()
            .estadoPublicacion(EstadoPublicacion.PENDIENTE)
            .reintentos(-1)
            .maxReintentos(5)
            .proximoIntentoEn(Instant.now())
            .build();
        assertFalse(negativo.cumpleInvariantesEstructurales());
    }

    @Test
    @DisplayName("Debe validar que un evento FALLIDO conserve la traza de error y limpie el lease")
    void debeValidarInvarianteFallido() {
        OutboxEvent fallidoValido = OutboxEvent.builder()
            .estadoPublicacion(EstadoPublicacion.FALLIDO)
            .reintentos(5)
            .maxReintentos(5)
            .ultimoError("RabbitMQ broker connection timeout tras 5 intentos")
            .build();
        assertTrue(fallidoValido.cumpleInvariantesEstructurales());

        OutboxEvent fallidoSinError = OutboxEvent.builder()
            .estadoPublicacion(EstadoPublicacion.FALLIDO)
            .reintentos(5)
            .maxReintentos(5)
            .build();
        assertFalse(fallidoSinError.cumpleInvariantesEstructurales());
    }
}
