package pe.gob.pj.ayacucho.identity.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * DTO de solicitud para rotación de sesión ({@code POST /api/v1/auth/refresh}).
 * <p>
 * Conforme a TASK-ID-11, RF-03 y {@code design.md} §4.1.
 * <p>
 * Seguridad (RNF-SEC-06): {@link #toString()} oculta el valor del token de refresco.
 *
 * @param refreshToken token de refresco presentado por el cliente
 */
public record RefreshTokenRequest(
        @NotBlank(message = "El token de refresco es obligatorio")
        @Size(max = 128, message = "El token de refresco excede la longitud permitida")
        String refreshToken
) {

    @Override
    public String toString() {
        return "RefreshTokenRequest[refreshToken=[REDACTED]]";
    }
}
