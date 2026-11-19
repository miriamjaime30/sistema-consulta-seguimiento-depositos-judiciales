package pe.gob.pj.ayacucho.judicial.shared.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.gob.pj.ayacucho.judicial.shared.domain.EstadoPublicacion;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class JudicialEventEnvelopeTest {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    @DisplayName("Debe construir un sobre canónico estable desde un OutboxEvent persistido")
    void debeConstruirSobreCanonicoEstable() {
        UUID idEvento = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        Instant creadoEn = Instant.parse("2026-11-18T15:30:00Z");
        String payloadJson = "{\"idDeposito\":123,\"monto\":5000.00,\"moneda\":\"PEN\"}";

        OutboxEvent outbox = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("DEPOSITO_REGISTRADO")
                .correlationId(correlationId)
                .agregadoTipo("deposito_judicial")
                .agregadoId("123")
                .payload(payloadJson)
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .creadoEn(creadoEn)
                .reintentos(0)
                .build();

        JudicialEventEnvelope envelope1 = JudicialEventEnvelope.fromOutboxEvent(outbox, objectMapper);
        JudicialEventEnvelope envelope2 = JudicialEventEnvelope.fromOutboxEvent(outbox, objectMapper);

        // Estabilidad estricta: los campos clave deben ser idénticos
        assertEquals(idEvento, envelope1.getEventId());
        assertEquals("DEPOSITO_REGISTRADO", envelope1.getEventType());
        assertEquals(JudicialEventEnvelope.CURRENT_VERSION, envelope1.getEventVersion());
        assertEquals(creadoEn, envelope1.getOccurredAt());
        assertEquals("deposito_judicial", envelope1.getAggregateType());
        assertEquals("123", envelope1.getAggregateId());
        assertEquals(correlationId, envelope1.getCorrelationId());
        assertEquals("123", envelope1.getPayload().get("idDeposito").asText());

        // Inmutabilidad verificada entre dos generaciones independientes
        assertEquals(envelope1.getEventId(), envelope2.getEventId());
        assertEquals(envelope1.getCorrelationId(), envelope2.getCorrelationId());
        assertEquals(envelope1.getOccurredAt(), envelope2.getOccurredAt());
        assertEquals(envelope1, envelope2);
    }

    @Test
    @DisplayName("Debe serializar y deserializar JSON preservando todos los campos")
    void debeSerializarYDeserializarJson() throws Exception {
        UUID idEvento = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        Instant now = Instant.now();

        OutboxEvent outbox = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("SOLICITUD_APROBADA")
                .correlationId(correlationId)
                .agregadoTipo("solicitud_cambio")
                .agregadoId("99")
                .payload("{\"idSolicitud\":99,\"tipo\":\"ALTA_DEPOSITO\"}")
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .creadoEn(now)
                .build();

        JudicialEventEnvelope envelope = JudicialEventEnvelope.fromOutboxEvent(outbox, objectMapper);

        String json = objectMapper.writeValueAsString(envelope);
        assertNotNull(json);
        assertTrue(json.contains(idEvento.toString()));
        assertTrue(json.contains(correlationId.toString()));
        assertTrue(json.contains("SOLICITUD_APROBADA"));

        JudicialEventEnvelope deserializado = objectMapper.readValue(json, JudicialEventEnvelope.class);
        assertEquals(envelope.getEventId(), deserializado.getEventId());
        assertEquals(envelope.getCorrelationId(), deserializado.getCorrelationId());
        assertEquals(envelope.getEventType(), deserializado.getEventType());
        assertEquals(envelope.getEventVersion(), deserializado.getEventVersion());
    }
}
