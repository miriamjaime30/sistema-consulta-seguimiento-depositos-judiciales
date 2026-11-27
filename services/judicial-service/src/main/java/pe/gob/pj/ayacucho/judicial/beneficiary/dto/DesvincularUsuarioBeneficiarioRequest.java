package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Solicitud explícita y justificada de desvinculación de la cuenta de usuario asociada a un beneficiario.
 */
public record DesvincularUsuarioBeneficiarioRequest(
        @NotNull(message = "El identificador actual esperado de la cuenta vinculada es obligatorio")
        UUID idUsuarioActualEsperado,

        @NotBlank(message = "El motivo de la desvinculación es obligatorio")
        @Size(min = 10, max = 500, message = "El motivo debe tener entre 10 y 500 caracteres")
        String motivo
) {
}
