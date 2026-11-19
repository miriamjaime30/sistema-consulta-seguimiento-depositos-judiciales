package pe.gob.pj.ayacucho.judicial.shared.event;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Sobre canónico de eventos emitidos hacia RabbitMQ (JudicialEventEnvelope v1.0).
 * Todos los campos provienen estrictamente de columnas persistidas en la tabla 'outbox_event'
 * y permanecen inmutables durante todos los reintentos.
 */
public class JudicialEventEnvelope implements Serializable {

    public static final String CURRENT_VERSION = "1.0";

    @JsonProperty("eventId")
    private final UUID eventId;

    @JsonProperty("eventType")
    private final String eventType;

    @JsonProperty("eventVersion")
    private final String eventVersion;

    @JsonProperty("occurredAt")
    private final Instant occurredAt;

    @JsonProperty("aggregateType")
    private final String aggregateType;

    @JsonProperty("aggregateId")
    private final String aggregateId;

    @JsonProperty("correlationId")
    private final UUID correlationId;

    @JsonProperty("payload")
    private final JsonNode payload;

    @JsonCreator
    public JudicialEventEnvelope(
            @JsonProperty("eventId") UUID eventId,
            @JsonProperty("eventType") String eventType,
            @JsonProperty("eventVersion") String eventVersion,
            @JsonProperty("occurredAt") Instant occurredAt,
            @JsonProperty("aggregateType") String aggregateType,
            @JsonProperty("aggregateId") String aggregateId,
            @JsonProperty("correlationId") UUID correlationId,
            @JsonProperty("payload") JsonNode payload) {
        this.eventId = Objects.requireNonNull(eventId, "eventId no puede ser nulo");
        this.eventType = Objects.requireNonNull(eventType, "eventType no puede ser nulo");
        this.eventVersion = eventVersion != null ? eventVersion : CURRENT_VERSION;
        this.occurredAt = Objects.requireNonNull(occurredAt, "occurredAt no puede ser nulo");
        this.aggregateType = Objects.requireNonNull(aggregateType, "aggregateType no puede ser nulo");
        this.aggregateId = Objects.requireNonNull(aggregateId, "aggregateId no puede ser nulo");
        this.correlationId = Objects.requireNonNull(correlationId, "correlationId no puede ser nulo");
        this.payload = payload;
    }

    /**
     * Construye el sobre a partir de un OutboxEvent persistido.
     * Garantiza que eventId, correlationId y occurredAt se deriven de la fila original.
     */
    public static JudicialEventEnvelope fromOutboxEvent(OutboxEvent outbox, ObjectMapper objectMapper) {
        Objects.requireNonNull(outbox, "OutboxEvent no puede ser nulo");
        JsonNode parsedPayload;
        try {
            parsedPayload = objectMapper.readTree(outbox.getPayload());
        } catch (Exception e) {
            throw new IllegalArgumentException("Error deserializando payload JSON del OutboxEvent " + outbox.getIdEvento(), e);
        }

        return new JudicialEventEnvelope(
                outbox.getIdEvento(),
                outbox.getTipoEvento(),
                CURRENT_VERSION,
                outbox.getCreadoEn(),
                outbox.getAgregadoTipo(),
                outbox.getAgregadoId(),
                outbox.getCorrelationId(),
                parsedPayload
        );
    }

    public UUID getEventId() { return eventId; }
    public String getEventType() { return eventType; }
    public String getEventVersion() { return eventVersion; }
    public Instant getOccurredAt() { return occurredAt; }
    public String getAggregateType() { return aggregateType; }
    public String getAggregateId() { return aggregateId; }
    public UUID getCorrelationId() { return correlationId; }
    public JsonNode getPayload() { return payload; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        JudicialEventEnvelope that = (JudicialEventEnvelope) o;
        return Objects.equals(eventId, that.eventId) &&
               Objects.equals(eventType, that.eventType) &&
               Objects.equals(eventVersion, that.eventVersion) &&
               Objects.equals(occurredAt, that.occurredAt) &&
               Objects.equals(aggregateType, that.aggregateType) &&
               Objects.equals(aggregateId, that.aggregateId) &&
               Objects.equals(correlationId, that.correlationId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(eventId, eventType, eventVersion, occurredAt, aggregateType, aggregateId, correlationId);
    }

    @Override
    public String toString() {
        return "JudicialEventEnvelope{" +
                "eventId=" + eventId +
                ", eventType='" + eventType + '\'' +
                ", eventVersion='" + eventVersion + '\'' +
                ", occurredAt=" + occurredAt +
                ", aggregateType='" + aggregateType + '\'' +
                ", aggregateId='" + aggregateId + '\'' +
                ", correlationId=" + correlationId +
                '}';
    }
}
