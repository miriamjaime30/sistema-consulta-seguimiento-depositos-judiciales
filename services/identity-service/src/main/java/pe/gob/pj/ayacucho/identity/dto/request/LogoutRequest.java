package pe.gob.pj.ayacucho.identity.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * DTO de solicitud para cierre explícito de sesión ({@code POST /api/v1/auth/logout}).
 * <p>
 * Conforme a TASK-ID-11, RF-02 y {@code design.md} §4.1.
 * <p>
 * Seguridad (RNF-SEC-06): {@link #toString()} oculta el valor del token de refresco.
 *
 * @param refreshToken token de refresco cuya sesión debe revocarse en PostgreSQL
 */
public record LogoutRequest(
        @NotBlank(message = "El token de refresco es obligatorio")
        @Size(max = 128, message = "El token de refresco excede la longitud permitida")
        String refreshToken
) {

    @Override
    public String toString() {
        return "LogoutRequest[refreshToken=[REDACTED]]";
    }
}
