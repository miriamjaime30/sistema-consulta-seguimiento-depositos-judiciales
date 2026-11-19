package pe.gob.pj.ayacucho.judicial.shared.service;

import pe.gob.pj.ayacucho.judicial.shared.domain.EstadoPublicacion;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

/**
 * Servicio de registro de eventos en el Outbox transaccional.
 * Siempre debe invocarse dentro de la misma @Transactional del caso de uso de negocio
 * para garantizar atomicidad entre la mutación de datos y el registro del evento.
 */
@Service
public class OutboxService {

    private final OutboxEventRepository outboxEventRepository;

    public OutboxService(OutboxEventRepository outboxEventRepository) {
        this.outboxEventRepository = outboxEventRepository;
    }

    /**
     * Registra un evento en el outbox con estado PENDIENTE.
     * El evento tendrá proximo_intento_en = ahora (disponible inmediatamente para el publisher).
     *
     * @param tipoEvento   Tipo lógico del evento (ej. "DEPOSITO_REGISTRADO")
     * @param agregadoTipo Tipo de agregado (ej. "deposito_judicial")
     * @param agregadoId   ID del agregado como String
     * @param payload      JSON serializado del payload del evento
     */
    public OutboxEvent registrarEvento(String tipoEvento, String agregadoTipo,
                                       String agregadoId, String payload) {
        return registrarEvento(tipoEvento, agregadoTipo, agregadoId, payload, UUID.randomUUID());
    }

    /**
     * Registra un evento en el outbox con correlationId explícito y estado PENDIENTE.
     *
     * @param tipoEvento    Tipo lógico del evento (ej. "DEPOSITO_REGISTRADO")
     * @param agregadoTipo  Tipo de agregado (ej. "deposito_judicial")
     * @param agregadoId    ID del agregado como String
     * @param payload       JSON serializado del payload del evento
     * @param correlationId UUID de correlación para trazabilidad distribuida
     */
    public OutboxEvent registrarEvento(String tipoEvento, String agregadoTipo,
                                       String agregadoId, String payload, java.util.UUID correlationId) {
        OutboxEvent evento = OutboxEvent.builder()
            .tipoEvento(tipoEvento)
            .correlationId(correlationId != null ? correlationId : java.util.UUID.randomUUID())
            .agregadoTipo(agregadoTipo)
            .agregadoId(agregadoId)
            .payload(payload)
            .estadoPublicacion(EstadoPublicacion.PENDIENTE)
            .reintentos(0)
            .maxReintentos(5)
            .proximoIntentoEn(Instant.now())
            .build();
        return outboxEventRepository.save(evento);
    }
}
