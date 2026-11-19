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
 *
 * <p><b>TASK-JUD-SHARED-01:</b> Se añade {@link #registrarEventoV2} para soportar eventos
 * con versionado de contrato ({@code eventVersion = "2.0"}) y versionado monotónico
 * de agregados ({@code aggregateVersion >= 1}).
 * Los métodos {@link #registrarEvento(String, String, String, String)} y
 * {@link #registrarEvento(String, String, String, String, UUID)} se conservan sin cambios
 * para compatibilidad con eventos históricos v1.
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

    /**
     * Registra un evento v2 (ECST) en el outbox con versionado de contrato y de agregado explícitos.
     * DEBE invocarse dentro del {@code @Transactional} del caso de uso de negocio para garantizar
     * atomicidad entre la mutación del agregado y el registro del evento.
     *
     * <p>Semántica de los parámetros de versionado:
     * <ul>
     *   <li>{@code aggregateVersion}: versión monotónica del agregado en el instante de la mutación.
     *       Debe ser &gt;= 1 y estrictamente creciente por {@code agregadoId}.
     *   <li>{@code eventVersion}: versión del contrato de payload JSON.
     *       Solo se acepta {@link OutboxEvent#EVENT_VERSION_V2} ("2.0").
     * </ul>
     *
     * @param tipoEvento       Tipo lógico del evento (ej. "DEPOSITO_VERSIONADO")
     * @param agregadoTipo     Tipo de agregado (ej. "deposito_judicial")
     * @param agregadoId       ID del agregado como String
     * @param payload          JSON serializado del estado consolidado del agregado (ECST)
     * @param correlationId    UUID de correlación; si es {@code null} se genera uno aleatorio
     * @param aggregateVersion versión monotónica del agregado; debe ser &gt;= 1
     * @param eventVersion     versión del contrato de payload; usar {@link OutboxEvent#EVENT_VERSION_V2}
     * @return el {@link OutboxEvent} persistido con estado PENDIENTE
     * @throws IllegalArgumentException si {@code aggregateVersion} &lt; 1 o
     *                                  {@code eventVersion} no es {@link OutboxEvent#EVENT_VERSION_V2}
     */
    public OutboxEvent registrarEventoV2(String tipoEvento, String agregadoTipo,
                                         String agregadoId, String payload,
                                         UUID correlationId, long aggregateVersion,
                                         String eventVersion) {
        if (aggregateVersion < 1) {
            throw new IllegalArgumentException(
                "aggregateVersion debe ser >= 1 para eventos v2. Valor recibido: " + aggregateVersion);
        }
        if (!OutboxEvent.EVENT_VERSION_V2.equals(eventVersion)) {
            throw new IllegalArgumentException(
                "eventVersion debe ser '" + OutboxEvent.EVENT_VERSION_V2
                    + "' para eventos v2. Valor recibido: " + eventVersion);
        }
        OutboxEvent evento = OutboxEvent.builder()
            .tipoEvento(tipoEvento)
            .correlationId(correlationId != null ? correlationId : UUID.randomUUID())
            .agregadoTipo(agregadoTipo)
            .agregadoId(agregadoId)
            .payload(payload)
            .eventVersion(eventVersion)
            .aggregateVersion(aggregateVersion)
            .estadoPublicacion(EstadoPublicacion.PENDIENTE)
            .reintentos(0)
            .maxReintentos(5)
            .proximoIntentoEn(Instant.now())
            .build();
        return outboxEventRepository.save(evento);
    }
}
