package pe.gob.pj.ayacucho.identity.dto.response;

/**
 * Respuesta pública neutral tras recibir una solicitud de recuperación de contraseña (RF-04).
 * Jamás revela existencia de cuenta ni expone tokens.
 */
public record PasswordRecoveryAcceptedResponse(
        String message
) {
}
