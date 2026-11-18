package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import jakarta.validation.constraints.*;

import java.time.Instant;

/**
 * DTO para crear una asociación entre beneficiario y expediente.
 */
public record CrearAsociacionRequest(

    @NotNull(message = "El ID del beneficiario es obligatorio")
    Long idBeneficiario,

    @NotNull(message = "El ID del expediente es obligatorio")
    Long idExpediente,

    @NotBlank(message = "La relación con el expediente es obligatoria")
    @Size(max = 50, message = "La relación no puede superar 50 caracteres")
    String relacionExpediente,

    Instant fechaInicio,

    Instant fechaFin,

    @Size(max = 255, message = "La observación no puede superar 255 caracteres")
    String observacion
) {}
