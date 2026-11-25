package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * DTO de entrada para solicitar la revocación de una asociación mediante cuatro ojos.
 */
public record SolicitarRevocacionAsociacionRequest(

    @NotBlank(message = "El motivo de revocación es obligatorio")
    @Size(max = 500, message = "El motivo de revocación no puede exceder los 500 caracteres")
    String motivo,

    @Pattern(regexp = "^[0-9a-fA-F]{64}$", message = "El hash SHA-256 del sustento debe tener exactamente 64 caracteres hexadecimales")
    String documentoHashSha256
) {
    public SolicitarRevocacionAsociacionRequest(String motivo) {
        this(motivo, null);
    }
}
