package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * DTO de entrada para búsqueda de beneficiario por DNI sin exponer PII en la URL.
 */
public record BuscarBeneficiarioPorDniRequest(
    @NotBlank(message = "El DNI es obligatorio")
    @Pattern(regexp = "\\d{8}", message = "El DNI debe tener exactamente 8 dígitos numéricos")
    String dni
) {}
