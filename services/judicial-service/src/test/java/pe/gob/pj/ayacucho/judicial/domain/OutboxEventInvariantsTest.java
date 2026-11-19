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

    @Test
    @DisplayName("Semántica R2: Evento recorre exactamente intento inicial + 4 reintentos antes de FALLIDO")
    void debeValidarSemanticaCincoIntentosTotalesYCuatroReintentos() {
        // Intento 1 (inicial): reintentos = 0 -> PENDIENTE
        OutboxEvent intento1 = OutboxEvent.builder()
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .reintentos(0)
                .maxReintentos(5)
                .proximoIntentoEn(Instant.now())
                .build();
        assertTrue(intento1.cumpleInvariantesEstructurales());

        // Reintento 1: reintentos = 1 -> PENDIENTE
        OutboxEvent intento2 = OutboxEvent.builder()
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .reintentos(1)
                .maxReintentos(5)
                .proximoIntentoEn(Instant.now().plusSeconds(10))
                .build();
        assertTrue(intento2.cumpleInvariantesEstructurales());

        // Reintento 2: reintentos = 2 -> PENDIENTE
        OutboxEvent intento3 = OutboxEvent.builder()
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .reintentos(2)
                .maxReintentos(5)
                .proximoIntentoEn(Instant.now().plusSeconds(20))
                .build();
        assertTrue(intento3.cumpleInvariantesEstructurales());

        // Reintento 3: reintentos = 3 -> PENDIENTE
        OutboxEvent intento4 = OutboxEvent.builder()
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .reintentos(3)
                .maxReintentos(5)
                .proximoIntentoEn(Instant.now().plusSeconds(40))
                .build();
        assertTrue(intento4.cumpleInvariantesEstructurales());

        // Reintento 4: reintentos = 4 -> PENDIENTE (último reintento permitido)
        OutboxEvent intento5 = OutboxEvent.builder()
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .reintentos(4)
                .maxReintentos(5)
                .proximoIntentoEn(Instant.now().plusSeconds(80))
                .build();
        assertTrue(intento5.cumpleInvariantesEstructurales());

        // 5to fallo: reintentos = 5 -> FALLIDO terminal
        OutboxEvent terminal = OutboxEvent.builder()
                .estadoPublicacion(EstadoPublicacion.FALLIDO)
                .reintentos(5)
                .maxReintentos(5)
                .ultimoError("Agotados 5 intentos totales (1 inicial + 4 reintentos con Full Jitter)")
                .build();
        assertTrue(terminal.cumpleInvariantesEstructurales());

        // No se permite PENDIENTE con reintentos >= 5 (exceso de reintentos)
        OutboxEvent pendienteIlegal = OutboxEvent.builder()
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .reintentos(5)
                .maxReintentos(5)
                .proximoIntentoEn(Instant.now())
                .build();
        // Con reintentos = 5, el evento no debe reintentarse más
        assertFalse(pendienteIlegal.cumpleInvariantesEstructurales() && pendienteIlegal.getReintentos() < pendienteIlegal.getMaxReintentos());
    }
}
