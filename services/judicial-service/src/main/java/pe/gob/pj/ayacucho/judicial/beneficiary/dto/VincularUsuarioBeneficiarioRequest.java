package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Solicitud de vinculación inicial de un beneficiario judicial con su cuenta de usuario
 * exclusiva del portal de beneficiarios.
 */
public record VincularUsuarioBeneficiarioRequest(
        @NotNull(message = "El identificador de la cuenta de usuario es obligatorio")
        UUID idUsuario,

        @Size(max = 500, message = "El motivo no puede exceder 500 caracteres")
        String motivo
) {
}
