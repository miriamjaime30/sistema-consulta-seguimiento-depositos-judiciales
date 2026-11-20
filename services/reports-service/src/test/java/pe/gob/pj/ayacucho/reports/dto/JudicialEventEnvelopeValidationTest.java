package pe.gob.pj.ayacucho.reports.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JudicialEventEnvelopeValidationTest {

    private Validator validator;

    @BeforeEach
    void setUp() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            this.validator = factory.getValidator();
        }
    }

    private ExpedienteEventPayload crearPayloadValido(Long expedienteId, Long versionAgregado) {
        return new ExpedienteEventPayload(
            expedienteId,
            "00123-2026-0-0501-JR-PE-01",
            2026,
            "0501",
            "JIP",
            "PENAL",
            "1",
            "EN_TRAMITE",
            "CIVIL",
            Instant.now(),
            Instant.now(),
            versionAgregado
        );
    }

    private JudicialEventEnvelope crearSobreValido(Long aggregateVersion, ExpedienteEventPayload payload) {
        return new JudicialEventEnvelope(
            UUID.randomUUID(),
            "EXPEDIENTE_REGISTRADO",
            "2.0",
            Instant.now(),
            "expediente",
            "10520",
            aggregateVersion,
            UUID.randomUUID(),
            payload
        );
    }

    @Test
    @DisplayName("Sobre y payload con valores válidos dentro de rango seguro no deben tener violaciones")
    void testValidacionExitosa() {
        ExpedienteEventPayload payload = crearPayloadValido(10520L, 1L);
        JudicialEventEnvelope envelope = crearSobreValido(1L, payload);

        Set<ConstraintViolation<JudicialEventEnvelope>> violations = validator.validate(envelope);
        assertThat(violations).isEmpty();
    }

    @Test
    @DisplayName("Validación efectiva de expedienteId: Bean Validation y Constructor rechazan valores fuera de rango")
    void testValidacionExpedienteId() {
        // 1. Constructor domain check
        assertThatThrownBy(() -> crearPayloadValido(0L, 1L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("expedienteId");

        assertThatThrownBy(() -> crearPayloadValido(-1L, 1L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("expedienteId");

        assertThatThrownBy(() -> crearPayloadValido(9007199254740992L, 1L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("expedienteId");

        // 2. Bean Validation metadata checks
        Set<ConstraintViolation<ExpedienteEventPayload>> violationsMin =
            validator.validateValue(ExpedienteEventPayload.class, "expedienteId", 0L);
        assertThat(violationsMin).isNotEmpty();

        Set<ConstraintViolation<ExpedienteEventPayload>> violationsMax =
            validator.validateValue(ExpedienteEventPayload.class, "expedienteId", 9007199254740992L);
        assertThat(violationsMax).isNotEmpty();

        // 3. Valor límite seguro máximo (2^53 - 1) es aceptado
        ExpedienteEventPayload payloadMax = crearPayloadValido(9007199254740991L, 1L);
        assertThat(payloadMax.expedienteId()).isEqualTo(9007199254740991L);
        Set<ConstraintViolation<ExpedienteEventPayload>> violationsValidMax =
            validator.validateValue(ExpedienteEventPayload.class, "expedienteId", 9007199254740991L);
        assertThat(violationsValidMax).isEmpty();
    }

    @Test
    @DisplayName("Validación efectiva de aggregateVersion: Bean Validation y Constructor rechazan valores fuera de rango")
    void testValidacionAggregateVersion() {
        ExpedienteEventPayload payload = crearPayloadValido(10520L, 1L);

        // 1. Constructor domain check
        assertThatThrownBy(() -> crearSobreValido(0L, payload))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("aggregateVersion");

        assertThatThrownBy(() -> crearSobreValido(-5L, payload))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("aggregateVersion");

        assertThatThrownBy(() -> crearSobreValido(9007199254740992L, payload))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("aggregateVersion");

        // 2. Bean Validation metadata checks
        Set<ConstraintViolation<JudicialEventEnvelope>> violationsMin =
            validator.validateValue(JudicialEventEnvelope.class, "aggregateVersion", 0L);
        assertThat(violationsMin).isNotEmpty();

        Set<ConstraintViolation<JudicialEventEnvelope>> violationsMax =
            validator.validateValue(JudicialEventEnvelope.class, "aggregateVersion", 9007199254740992L);
        assertThat(violationsMax).isNotEmpty();

        // 3. Valor límite seguro máximo (2^53 - 1) es aceptado
        JudicialEventEnvelope envelopeMax = crearSobreValido(9007199254740991L, payload);
        assertThat(envelopeMax.getAggregateVersion()).isEqualTo(9007199254740991L);
        Set<ConstraintViolation<JudicialEventEnvelope>> violationsValidMax =
            validator.validateValue(JudicialEventEnvelope.class, "aggregateVersion", 9007199254740991L);
        assertThat(violationsValidMax).isEmpty();
    }

    @Test
    @DisplayName("Validación efectiva de versionAgregado: Bean Validation y Constructor rechazan valores fuera de rango")
    void testValidacionVersionAgregado() {
        // 1. Constructor domain check
        assertThatThrownBy(() -> crearPayloadValido(10520L, 0L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("versionAgregado");

        assertThatThrownBy(() -> crearPayloadValido(10520L, -10L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("versionAgregado");

        assertThatThrownBy(() -> crearPayloadValido(10520L, 9007199254740992L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("versionAgregado");

        // 2. Bean Validation metadata checks
        Set<ConstraintViolation<ExpedienteEventPayload>> violationsMin =
            validator.validateValue(ExpedienteEventPayload.class, "versionAgregado", 0L);
        assertThat(violationsMin).isNotEmpty();

        Set<ConstraintViolation<ExpedienteEventPayload>> violationsMax =
            validator.validateValue(ExpedienteEventPayload.class, "versionAgregado", 9007199254740992L);
        assertThat(violationsMax).isNotEmpty();

        // 3. Valor límite seguro máximo (2^53 - 1) es aceptado
        ExpedienteEventPayload payloadMax = crearPayloadValido(10520L, 9007199254740991L);
        assertThat(payloadMax.versionAgregado()).isEqualTo(9007199254740991L);
        Set<ConstraintViolation<ExpedienteEventPayload>> violationsValidMax =
            validator.validateValue(ExpedienteEventPayload.class, "versionAgregado", 9007199254740991L);
        assertThat(violationsValidMax).isEmpty();
    }

    @Test
    @DisplayName("Rechaza eventVersion distinto a '2.0'")
    void testRechazaEventVersionInvalido() {
        ExpedienteEventPayload payload = crearPayloadValido(10520L, 1L);
        JudicialEventEnvelope envelope = new JudicialEventEnvelope(
            UUID.randomUUID(),
            "EXPEDIENTE_REGISTRADO",
            "1.0",
            Instant.now(),
            "expediente",
            "10520",
            1L,
            UUID.randomUUID(),
            payload
        );

        Set<ConstraintViolation<JudicialEventEnvelope>> violations = validator.validate(envelope);
        assertThat(violations).anyMatch(v -> v.getPropertyPath().toString().equals("eventVersion"));
    }

    @Test
    @DisplayName("Rechaza aggregateType distinto a 'expediente' en minúsculas")
    void testRechazaAggregateTypeInvalido() {
        ExpedienteEventPayload payload = crearPayloadValido(10520L, 1L);
        JudicialEventEnvelope envelope = new JudicialEventEnvelope(
            UUID.randomUUID(),
            "EXPEDIENTE_REGISTRADO",
            "2.0",
            Instant.now(),
            "EXPEDIENTE", // Incorrecto (mayúsculas)
            "10520",
            1L,
            UUID.randomUUID(),
            payload
        );

        Set<ConstraintViolation<JudicialEventEnvelope>> violations = validator.validate(envelope);
        assertThat(violations).anyMatch(v -> v.getPropertyPath().toString().equals("aggregateType"));
    }
}
