package pe.gob.pj.ayacucho.reports.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.gob.pj.ayacucho.reports.config.JacksonConfig;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class JudicialEventContractTest {

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        this.objectMapper = new JacksonConfig().objectMapper();
    }

    @Test
    @DisplayName("1. Deserialización exacta del JSON real emitido por el productor judicial-service")
    void testDeserializacionJsonRealProductor() throws Exception {
        String jsonProductor = """
            {
              "eventId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
              "eventType": "EXPEDIENTE_REGISTRADO",
              "eventVersion": "2.0",
              "occurredAt": "2026-11-19T20:15:30.123456Z",
              "aggregateType": "expediente",
              "aggregateId": "10520",
              "aggregateVersion": 1,
              "correlationId": "a1b2c3d4-e5f6-7a8b-9c0d-1e2f3a4b5c6d",
              "payload": {
                "expedienteId": 10520,
                "numeroExpediente": "00123-2026-0-0501-JR-PE-01",
                "anio": 2026,
                "codigoDistritoJudicial": "0501",
                "tipoOrgano": "JIP",
                "especialidad": "PENAL",
                "numeroJuzgado": "1",
                "estado": "EN_TRAMITE",
                "materia": "DELITOS CONTRA LA ADMINISTRACION PUBLICA",
                "fechaRegistro": "2026-11-19T18:00:00.000000Z",
                "fechaActualizacion": "2026-11-19T20:15:30.123456Z",
                "versionAgregado": 1
              }
            }
            """;

        JudicialEventEnvelope envelope = objectMapper.readValue(jsonProductor, JudicialEventEnvelope.class);

        assertThat(envelope).isNotNull();
        assertThat(envelope.getEventId()).isEqualTo(UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479"));
        assertThat(envelope.getEventType()).isEqualTo("EXPEDIENTE_REGISTRADO");
        assertThat(envelope.getEventVersion()).isEqualTo("2.0");
        assertThat(envelope.getOccurredAt()).isEqualTo(Instant.parse("2026-11-19T20:15:30.123456Z"));
        assertThat(envelope.getAggregateType()).isEqualTo("expediente");
        assertThat(envelope.getAggregateId()).isEqualTo("10520");
        assertThat(envelope.getAggregateVersion()).isEqualTo(1L);
        assertThat(envelope.getCorrelationId()).isEqualTo(UUID.fromString("a1b2c3d4-e5f6-7a8b-9c0d-1e2f3a4b5c6d"));

        ExpedienteEventPayload payload = envelope.getPayload();
        assertThat(payload).isNotNull();
        assertThat(payload.expedienteId()).isEqualTo(10520L);
        assertThat(payload.numeroExpediente()).isEqualTo("00123-2026-0-0501-JR-PE-01");
        assertThat(payload.anio()).isEqualTo(2026);
        assertThat(payload.codigoDistritoJudicial()).isEqualTo("0501");
        assertThat(payload.tipoOrgano()).isEqualTo("JIP");
        assertThat(payload.especialidad()).isEqualTo("PENAL");
        assertThat(payload.numeroJuzgado()).isEqualTo("1");
        assertThat(payload.estado()).isEqualTo("EN_TRAMITE");
        assertThat(payload.materia()).isEqualTo("DELITOS CONTRA LA ADMINISTRACION PUBLICA");
        assertThat(payload.fechaRegistro()).isEqualTo(Instant.parse("2026-11-19T18:00:00.000000Z"));
        assertThat(payload.fechaActualizacion()).isEqualTo(Instant.parse("2026-11-19T20:15:30.123456Z"));
        assertThat(payload.versionAgregado()).isEqualTo(1L);
    }

    @Test
    @DisplayName("2. Serialización del sobre con nombres exactos ECST V2 y exclusión de timestamp/causationId/traceId")
    void testSerializacionSobreNombresExactos() throws Exception {
        ExpedienteEventPayload payload = new ExpedienteEventPayload(
            10520L,
            "00123-2026-0-0501-JR-PE-01",
            2026,
            "0501",
            "JIP",
            "PENAL",
            "1",
            "EN_TRAMITE",
            "CIVIL",
            Instant.parse("2026-11-19T18:00:00.000000Z"),
            Instant.parse("2026-11-19T20:15:30.123456Z"),
            1L
        );

        UUID eventId = UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479");
        UUID correlationId = UUID.fromString("a1b2c3d4-e5f6-7a8b-9c0d-1e2f3a4b5c6d");
        Instant occurredAt = Instant.parse("2026-11-19T20:15:30.123456Z");

        JudicialEventEnvelope envelope = new JudicialEventEnvelope(
            eventId,
            "EXPEDIENTE_REGISTRADO",
            "2.0",
            occurredAt,
            "expediente",
            "10520",
            1L,
            correlationId,
            payload
        );

        String json = objectMapper.writeValueAsString(envelope);
        JsonNode node = objectMapper.readTree(json);

        // Campos exactos obligatorios en el sobre
        assertThat(node.has("eventId")).isTrue();
        assertThat(node.has("eventType")).isTrue();
        assertThat(node.has("eventVersion")).isTrue();
        assertThat(node.has("occurredAt")).isTrue();
        assertThat(node.has("aggregateType")).isTrue();
        assertThat(node.has("aggregateId")).isTrue();
        assertThat(node.has("aggregateVersion")).isTrue();
        assertThat(node.has("correlationId")).isTrue();
        assertThat(node.has("payload")).isTrue();

        // Campos prohibidos que no forman parte del contrato
        assertThat(node.has("timestamp")).isFalse();
        assertThat(node.has("causationId")).isFalse();
        assertThat(node.has("traceId")).isFalse();

        // Comprobación de valores exactos
        assertThat(node.get("eventId").asText()).isEqualTo(eventId.toString());
        assertThat(node.get("correlationId").asText()).isEqualTo(correlationId.toString());
        assertThat(node.get("occurredAt").asText()).isEqualTo("2026-11-19T20:15:30.123456Z");
        assertThat(node.get("aggregateVersion").asLong()).isEqualTo(1L);
    }

    @Test
    @DisplayName("3. Verificación de los campos exactos del payload y exclusión estricta de nombres alternativos y PII")
    void testCamposExactosPayloadYExclusionPii() throws Exception {
        ExpedienteEventPayload payload = new ExpedienteEventPayload(
            10520L,
            "00123-2026-0-0501-JR-PE-01",
            2026,
            "0501",
            "JIP",
            "PENAL",
            "1",
            "EN_TRAMITE",
            "LABORAL",
            Instant.parse("2026-11-19T18:00:00.000000Z"),
            Instant.parse("2026-11-19T20:15:30.123456Z"),
            1L
        );

        String json = objectMapper.writeValueAsString(payload);
        JsonNode node = objectMapper.readTree(json);

        // Nombres canónicos exactos
        assertThat(node.has("expedienteId")).isTrue();
        assertThat(node.has("numeroExpediente")).isTrue();
        assertThat(node.has("anio")).isTrue();
        assertThat(node.has("codigoDistritoJudicial")).isTrue();
        assertThat(node.has("tipoOrgano")).isTrue();
        assertThat(node.has("especialidad")).isTrue();
        assertThat(node.has("numeroJuzgado")).isTrue();
        assertThat(node.has("estado")).isTrue();
        assertThat(node.has("materia")).isTrue();
        assertThat(node.has("fechaRegistro")).isTrue();
        assertThat(node.has("fechaActualizacion")).isTrue();
        assertThat(node.has("versionAgregado")).isTrue();

        // Nombres alternativos prohibidos
        assertThat(node.has("codigoOrgano")).isFalse();
        assertThat(node.has("organoJurisdiccional")).isFalse();
        assertThat(node.has("distritoJudicial")).isFalse();
        assertThat(node.has("proceso")).isFalse();

        // Datos protegidos PII prohibidos (Ley N° 29733)
        assertThat(node.has("juez")).isFalse();
        assertThat(node.has("secretario")).isFalse();
        assertThat(node.has("dni")).isFalse();
        assertThat(node.has("partes")).isFalse();
    }

    @Test
    @DisplayName("4. Preservación estricta de materia: null en serialización")
    void testPreservacionMateriaNull() throws Exception {
        ExpedienteEventPayload payload = new ExpedienteEventPayload(
            10520L,
            "00123-2026-0-0501-JR-PE-01",
            2026,
            "0501",
            "JIP",
            "PENAL",
            "1",
            "EN_TRAMITE",
            null, // materia es nula
            Instant.parse("2026-11-19T18:00:00.000000Z"),
            Instant.parse("2026-11-19T20:30:00.000000Z"),
            2L
        );

        String json = objectMapper.writeValueAsString(payload);

        assertThat(json).contains("\"materia\":null");
        JsonNode node = objectMapper.readTree(json);
        assertThat(node.has("materia")).isTrue();
        assertThat(node.get("materia").isNull()).isTrue();
    }

    @Test
    @DisplayName("5. Preservación de fechas sin truncamiento ni invención de precisión")
    void testPreservacionFechas() throws Exception {
        Instant microInstant = Instant.parse("2026-11-19T20:15:30.123456Z");
        Instant nanoInstant = Instant.parse("2026-11-19T20:15:30.123456789Z");
        Instant roundZeroInstant = Instant.parse("2026-11-19T18:00:00Z");

        // Caso microsegundos (6 decimales)
        String jsonMicro = objectMapper.writeValueAsString(microInstant);
        assertThat(jsonMicro).isEqualTo("\"2026-11-19T20:15:30.123456Z\"");
        assertThat(objectMapper.readValue(jsonMicro, Instant.class)).isEqualTo(microInstant);

        // Caso nanosegundos (9 decimales)
        String jsonNano = objectMapper.writeValueAsString(nanoInstant);
        assertThat(jsonNano).isEqualTo("\"2026-11-19T20:15:30.123456789Z\"");
        assertThat(objectMapper.readValue(jsonNano, Instant.class)).isEqualTo(nanoInstant);

        // Caso fracción cero (mantiene .000000Z para consistencia microsegundo)
        String jsonZero = objectMapper.writeValueAsString(roundZeroInstant);
        assertThat(jsonZero).isEqualTo("\"2026-11-19T18:00:00.000000Z\"");
        assertThat(objectMapper.readValue(jsonZero, Instant.class)).isEqualTo(roundZeroInstant);
    }
}
