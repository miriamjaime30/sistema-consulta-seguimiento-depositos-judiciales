package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Solicitud de corrección justificada de la cuenta de usuario vinculada a un beneficiario.
 * Exige precondición explícita ({@code idUsuarioActualEsperado}) para prevenir sobrescrituras silenciosas.
 */
public record CorregirVinculacionUsuarioRequest(
        @NotNull(message = "El identificador actual esperado de la cuenta vinculada es obligatorio")
        UUID idUsuarioActualEsperado,

        @NotNull(message = "El nuevo identificador de la cuenta de usuario es obligatorio")
        UUID idUsuarioNuevo,

        @NotBlank(message = "El motivo de la corrección es obligatorio")
        @Size(min = 10, max = 500, message = "El motivo debe tener entre 10 y 500 caracteres")
        String motivo
) {
}
