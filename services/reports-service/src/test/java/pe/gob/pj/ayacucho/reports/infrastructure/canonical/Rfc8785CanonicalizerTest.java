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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @Test
    @DisplayName("Canonización Unicode y ordenamiento por UTF-16 code units conforme a RFC 8785 sección 3.2.4")
    void testOrdenamientoUtf16YUnicode() {
        // En UTF-16 code units:
        // 'a' (0x0061) < 'a'+'ñ'+'o' (0x0061, 0x00F1) < 'z' (0x007A) < "\uD800\uDC00" (0xD800) < "\uE000" (0xE000)
        // Nota RFC 8785: U+10000 (\uD800\uDC00) ordena antes que U+E000 (\uE000) por UTF-16 code units
        String json = "{\"\\uE000\":\"b\",\"\\uD800\\uDC00\":\"a\",\"z\":1,\"a\":2,\"año\":2026}";
        CanonicalizationResult result = canonicalizer.canonicalizeJson(json);

        String expected = "{\"a\":2,\"año\":2026,\"z\":1,\"\uD800\uDC00\":\"a\",\"\uE000\":\"b\"}";
        assertThat(result.getCanonicalString()).isEqualTo(expected);
    }

    @Test
    @DisplayName("Escape estricto de caracteres de control y comillas conforme a RFC 8785 sección 3.2.2.2")
    void testEscapeCaracteresControl() {
        String json = "{\"text\":\"line1\\nline2\\t\\b\\f\\r\\\"\\\\\\u0000\\u001f\"}";
        CanonicalizationResult result = canonicalizer.canonicalizeJson(json);

        assertThat(result.getCanonicalString())
            .isEqualTo("{\"text\":\"line1\\nline2\\t\\b\\f\\r\\\"\\\\\\u0000\\u001f\"}");
    }

    @Test
    @DisplayName("Representación de números según JCS: ceros, enteros negativos, flotantes y rechazo de NaN/Infinity")
    void testRepresentacionNumerosJcs() {
        // Cero y cero negativo deben producir "0"
        assertThat(canonicalizer.canonicalizeJson("{\"zero\":0}").getCanonicalString())
            .isEqualTo("{\"zero\":0}");
        assertThat(canonicalizer.canonicalizeJson("{\"zero\":-0}").getCanonicalString())
            .isEqualTo("{\"zero\":0}");
        assertThat(canonicalizer.canonicalizeJson("{\"zero\":-0.0}").getCanonicalString())
            .isEqualTo("{\"zero\":0}");

        // Enteros negativos
        assertThat(canonicalizer.canonicalizeJson("{\"val\":-42}").getCanonicalString())
            .isEqualTo("{\"val\":-42}");

        // Flotantes que son enteros deben representarse sin decimal
        assertThat(canonicalizer.canonicalizeJson("{\"val\":5.0}").getCanonicalString())
            .isEqualTo("{\"val\":5}");

        // Flotantes con decimales
        assertThat(canonicalizer.canonicalizeJson("{\"val\":1.5}").getCanonicalString())
            .isEqualTo("{\"val\":1.5}");

        // Rechazo de NaN o Infinity
        assertThatThrownBy(() -> canonicalizer.canonicalizeJson("{\"val\":NaN}"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> canonicalizer.canonicalizeJson("{\"val\":Infinity}"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Arrays y estructuras anidadas preservan elementos nulos y orden")
    void testArraysYEstructurasAnidadas() {
        String json = "{\"list\":[3,null,\"test\",false,{\"b\":2,\"a\":1}]}";
        CanonicalizationResult result = canonicalizer.canonicalizeJson(json);

        assertThat(result.getCanonicalString())
            .isEqualTo("{\"list\":[3,null,\"test\",false,{\"a\":1,\"b\":2}]}");
    }
}
