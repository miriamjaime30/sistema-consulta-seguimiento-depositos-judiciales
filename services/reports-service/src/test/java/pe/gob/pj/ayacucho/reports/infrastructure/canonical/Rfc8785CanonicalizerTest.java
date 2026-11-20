package pe.gob.pj.ayacucho.reports.infrastructure.canonical;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.gob.pj.ayacucho.reports.config.JacksonConfig;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteEventPayload;
import pe.gob.pj.ayacucho.reports.dto.JudicialEventEnvelope;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class Rfc8785CanonicalizerTest {

    private Rfc8785Canonicalizer canonicalizer;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new JacksonConfig().objectMapper();
        this.canonicalizer = new Rfc8785Canonicalizer(objectMapper);
    }

    @Test
    @DisplayName("Vector 1: Expediente Registrado Canónico V2 debe producir exactamente 656 bytes y digest verificado")
    void testVector1_expedienteRegistradoCanonico() {
        String inputJson = """
            {
              "aggregateId": "10520",
              "aggregateType": "expediente",
              "aggregateVersion": 1,
              "correlationId": "a1b2c3d4-e5f6-7a8b-9c0d-1e2f3a4b5c6d",
              "eventId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
              "eventType": "EXPEDIENTE_REGISTRADO",
              "eventVersion": "2.0",
              "occurredAt": "2026-11-19T20:15:30.123456Z",
              "payload": {
                "anio": 2026,
                "codigoDistritoJudicial": "0501",
                "especialidad": "PENAL",
                "estado": "EN_TRAMITE",
                "expedienteId": 10520,
                "fechaActualizacion": "2026-11-19T20:15:30.123456Z",
                "fechaRegistro": "2026-11-19T18:00:00.000000Z",
                "materia": "DELITOS CONTRA LA ADMINISTRACION PUBLICA",
                "numeroExpediente": "00123-2026-0-0501-JR-PE-01",
                "numeroJuzgado": "1",
                "tipoOrgano": "JIP",
                "versionAgregado": 1
              }
            }
            """;

        CanonicalizationResult result = canonicalizer.canonicalizeJson(inputJson);

        assertThat(result.getByteLength()).isEqualTo(656);
        assertThat(result.getSha256Hex()).isEqualTo("1a09a01550f9ad66c38279f92c4c997a62d2c40ad68a67d1a7f3d1ebdb272de7");
    }

    @Test
    @DisplayName("Vector 2: Expediente Actualizado Canónico V2 con materia null debe producir 619 bytes y digest verificado")
    void testVector2_expedienteActualizadoConMateriaNull() {
        String inputJson = """
            {
              "aggregateId": "10520",
              "aggregateType": "expediente",
              "aggregateVersion": 2,
              "correlationId": "b2c3d4e5-f6a7-8b9c-0d1e-2f3a4b5c6d7e",
              "eventId": "0e9b6a12-8c45-4a11-9f22-123456789abc",
              "eventType": "EXPEDIENTE_ACTUALIZADO",
              "eventVersion": "2.0",
              "occurredAt": "2026-11-19T20:30:00.000000Z",
              "payload": {
                "anio": 2026,
                "codigoDistritoJudicial": "0501",
                "especialidad": "PENAL",
                "estado": "EN_TRAMITE",
                "expedienteId": 10520,
                "fechaActualizacion": "2026-11-19T20:30:00.000000Z",
                "fechaRegistro": "2026-11-19T18:00:00.000000Z",
                "materia": null,
                "numeroExpediente": "00123-2026-0-0501-JR-PE-01",
                "numeroJuzgado": "1",
                "tipoOrgano": "JIP",
                "versionAgregado": 2
              }
            }
            """;

        CanonicalizationResult result = canonicalizer.canonicalizeJson(inputJson);

        assertThat(result.getByteLength()).isEqualTo(619);
        assertThat(result.getSha256Hex()).isEqualTo("e2a3f82ca5034aadce82c05653d352ef9570db361c24832940df996abfc46b55");
        assertThat(result.getCanonicalString()).contains("\"materia\":null");
    }

    @Test
    @DisplayName("Canonización desde objeto Java JudicialEventEnvelope preserva ordenación y determinismo")
    void testCanonizacionDesdeObjetoJava() {
        ExpedienteEventPayload payload = new ExpedienteEventPayload(
            10520L,
            "00123-2026-0-0501-JR-PE-01",
            2026,
            "0501",
            "JIP",
            "PENAL",
            "1",
            "EN_TRAMITE",
            "DELITOS CONTRA LA ADMINISTRACION PUBLICA",
            Instant.parse("2026-11-19T18:00:00.000000Z"),
            Instant.parse("2026-11-19T20:15:30.123456Z"),
            1L
        );

        JudicialEventEnvelope envelope = new JudicialEventEnvelope(
            UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479"),
            "EXPEDIENTE_REGISTRADO",
            "2.0",
            Instant.parse("2026-11-19T20:15:30.123456Z"),
            "expediente",
            "10520",
            1L,
            UUID.fromString("a1b2c3d4-e5f6-7a8b-9c0d-1e2f3a4b5c6d"),
            payload
        );

        CanonicalizationResult result = canonicalizer.canonicalize(envelope);

        assertThat(result.getByteLength()).isEqualTo(656);
        assertThat(result.getSha256Hex()).isEqualTo("1a09a01550f9ad66c38279f92c4c997a62d2c40ad68a67d1a7f3d1ebdb272de7");
    }

    @Test
    @DisplayName("Canonización sobre número en límite seguro IEEE-754 (2^53 - 1)")
    void testLimiteSeguroIeee754() {
        long maxSafeInt = 9007199254740991L;
        String json = "{\"id\":" + maxSafeInt + "}";
        CanonicalizationResult result = canonicalizer.canonicalizeJson(json);

        assertThat(result.getCanonicalString()).isEqualTo("{\"id\":9007199254740991}");
    }
}
