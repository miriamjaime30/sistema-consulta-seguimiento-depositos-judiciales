package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import jakarta.validation.constraints.*;

/**
 * DTO de entrada para registrar un beneficiario judicial.
 * Restricción crítica: NO exponer en endpoints públicos.
 */
public record RegistrarBeneficiarioRequest(

    @NotBlank(message = "El DNI es obligatorio")
    @Pattern(regexp = "\\d{8}", message = "El DNI debe tener exactamente 8 dígitos numéricos")
    String dni,

    @NotBlank(message = "Los nombres son obligatorios")
    @Size(max = 100, message = "Los nombres no pueden superar 100 caracteres")
    String nombres,

    @NotBlank(message = "Los apellidos son obligatorios")
    @Size(max = 100, message = "Los apellidos no pueden superar 100 caracteres")
    String apellidos,

    @Size(max = 20, message = "El teléfono no puede superar 20 caracteres")
    String telefono,

    @Email(message = "El correo electrónico no es válido")
    @Size(max = 150, message = "El correo no puede superar 150 caracteres")
    String correo,

    @Size(max = 255, message = "La dirección no puede superar 255 caracteres")
    String direccion
) {}
