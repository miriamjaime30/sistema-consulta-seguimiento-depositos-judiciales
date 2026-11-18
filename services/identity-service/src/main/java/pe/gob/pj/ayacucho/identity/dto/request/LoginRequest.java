package pe.gob.pj.ayacucho.identity.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * DTO de solicitud para inicio de sesión de usuarios internos ({@code POST /api/v1/auth/login}).
 * <p>
 * Conforme a TASK-ID-11, RF-01 y {@code design.md} §4.1, el atributo {@code username}
 * acepta indistintamente el nombre de usuario o el correo institucional.
 * <p>
 * Seguridad (RNF-SEC-06): {@link #toString()} se sobrescribe expresamente para impedir
 * que identificadores o contraseñas se filtren accidentalmente en trazas o registros.
 *
 * @param username identificador de acceso (username o correo), obligatorio, máximo 150 caracteres
 * @param password contraseña en texto plano para verificación Argon2id, obligatoria, máximo 128 caracteres
 */
public record LoginRequest(
        @NotBlank(message = "El identificador de usuario es obligatorio")
        @Size(max = 150, message = "El identificador de usuario no debe exceder 150 caracteres")
        String username,

        @NotBlank(message = "La contraseña es obligatoria")
        @Size(max = 128, message = "La contraseña no debe exceder 128 caracteres")
        String password
) {

    @Override
    public String toString() {
        return "LoginRequest[username=[REDACTED], password=[REDACTED]]";
    }
}
