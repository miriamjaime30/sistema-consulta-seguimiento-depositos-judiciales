package pe.gob.pj.ayacucho.reports.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Sobre canónico de eventos judiciales ECST V2 recibidos desde RabbitMQ.
 * Transporta el payload enriquecido {@link ExpedienteEventPayload} junto con los metadatos de enrutamiento y causalidad.
 *
 * <p><b>Invariantes del Contrato V2:</b>
 * <ul>
 *   <li>{@code eventVersion}: Debe ser exactamente "2.0".</li>
 *   <li>{@code aggregateType}: "expediente" en minúsculas.</li>
 *   <li>{@code aggregateVersion}: Límite seguro [1, 9007199254740991] (IEEE-754 / RFC 8785).</li>
 * </ul>
 */
public class JudicialEventEnvelope implements Serializable {

    @NotNull(message = "eventId no puede ser nulo")
    @JsonProperty("eventId")
    private final UUID eventId;

    @NotBlank(message = "eventType no puede estar vacío")
    @JsonProperty("eventType")
    private final String eventType;

    @NotBlank(message = "eventVersion no puede estar vacío")
    @Pattern(regexp = "2\\.0", message = "eventVersion debe ser exactamente '2.0'")
    @JsonProperty("eventVersion")
    private final String eventVersion;

    @NotNull(message = "occurredAt no puede ser nulo")
    @JsonProperty("occurredAt")
    private final Instant occurredAt;

    @NotBlank(message = "aggregateType no puede estar vacío")
    @Pattern(regexp = "expediente", message = "aggregateType debe ser 'expediente' en minúsculas")
    @JsonProperty("aggregateType")
    private final String aggregateType;

    @NotBlank(message = "aggregateId no puede estar vacío")
    @JsonProperty("aggregateId")
    private final String aggregateId;

    @NotNull(message = "aggregateVersion no puede ser nulo")
    @Min(value = 1L, message = "aggregateVersion debe ser >= 1")
    @Max(value = 9007199254740991L, message = "aggregateVersion excede el límite seguro IEEE-754 (2^53 - 1)")
    @JsonProperty("aggregateVersion")
    private final Long aggregateVersion;

    @NotNull(message = "correlationId no puede ser nulo")
    @JsonProperty("correlationId")
    private final UUID correlationId;

    @NotNull(message = "payload no puede ser nulo")
    @Valid
    @JsonProperty("payload")
    private final ExpedienteEventPayload payload;

    @JsonCreator
    public JudicialEventEnvelope(
            @JsonProperty("eventId") UUID eventId,
            @JsonProperty("eventType") String eventType,
            @JsonProperty("eventVersion") String eventVersion,
            @JsonProperty("occurredAt") Instant occurredAt,
            @JsonProperty("aggregateType") String aggregateType,
            @JsonProperty("aggregateId") String aggregateId,
            @JsonProperty("aggregateVersion") Long aggregateVersion,
            @JsonProperty("correlationId") UUID correlationId,
            @JsonProperty("payload") ExpedienteEventPayload payload) {
        this.eventId = eventId;
        this.eventType = eventType;
        this.eventVersion = eventVersion != null ? eventVersion : "2.0";
        this.occurredAt = occurredAt;
        this.aggregateType = aggregateType;
        this.aggregateId = aggregateId;
        this.aggregateVersion = aggregateVersion;
        this.correlationId = correlationId;
        this.payload = payload;
    }

    public UUID getEventId() { return eventId; }
    public String getEventType() { return eventType; }
    public String getEventVersion() { return eventVersion; }
    public Instant getOccurredAt() { return occurredAt; }
    public String getAggregateType() { return aggregateType; }
    public String getAggregateId() { return aggregateId; }
    public Long getAggregateVersion() { return aggregateVersion; }
    public UUID getCorrelationId() { return correlationId; }
    public ExpedienteEventPayload getPayload() { return payload; }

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
               Objects.equals(aggregateVersion, that.aggregateVersion) &&
               Objects.equals(correlationId, that.correlationId) &&
               Objects.equals(payload, that.payload);
    }

    @Override
    public int hashCode() {
        return Objects.hash(eventId, eventType, eventVersion, occurredAt, aggregateType, aggregateId, aggregateVersion, correlationId, payload);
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
                ", aggregateVersion=" + aggregateVersion +
                ", correlationId=" + correlationId +
                '}';
    }
}
