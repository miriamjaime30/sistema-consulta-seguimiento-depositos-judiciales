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
    @DisplayName("Rechaza expedienteId fuera de rango (< 1 o > 9007199254740991)")
    void testRechazaExpedienteIdInvalido() {
        ExpedienteEventPayload payloadMenor = crearPayloadValido(0L, 1L);
        Set<ConstraintViolation<ExpedienteEventPayload>> violationsMenor = validator.validate(payloadMenor);
        assertThat(violationsMenor).anyMatch(v -> v.getPropertyPath().toString().equals("expedienteId"));

        ExpedienteEventPayload payloadMayor = crearPayloadValido(9007199254740992L, 1L);
        Set<ConstraintViolation<ExpedienteEventPayload>> violationsMayor = validator.validate(payloadMayor);
        assertThat(violationsMayor).anyMatch(v -> v.getPropertyPath().toString().equals("expedienteId"));
    }

    @Test
    @DisplayName("Rechaza aggregateVersion fuera de rango (< 1 o > 9007199254740991)")
    void testRechazaAggregateVersionInvalido() {
        ExpedienteEventPayload payload = crearPayloadValido(10520L, 1L);

        JudicialEventEnvelope envelopeMenor = crearSobreValido(0L, payload);
        Set<ConstraintViolation<JudicialEventEnvelope>> violationsMenor = validator.validate(envelopeMenor);
        assertThat(violationsMenor).anyMatch(v -> v.getPropertyPath().toString().equals("aggregateVersion"));

        JudicialEventEnvelope envelopeMayor = crearSobreValido(9007199254740992L, payload);
        Set<ConstraintViolation<JudicialEventEnvelope>> violationsMayor = validator.validate(envelopeMayor);
        assertThat(violationsMayor).anyMatch(v -> v.getPropertyPath().toString().equals("aggregateVersion"));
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
