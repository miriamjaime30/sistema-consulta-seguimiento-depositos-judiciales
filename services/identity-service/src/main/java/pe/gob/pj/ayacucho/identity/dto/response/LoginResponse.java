package pe.gob.pj.ayacucho.identity.dto.response;

import java.util.List;
import java.util.UUID;

/**
 * DTO de respuesta para una autenticación exitosa ({@code POST /api/v1/auth/login}).
 * <p>
 * Conforme a TASK-ID-11, RF-01 (CA-01.1) y {@code design.md} §4.1.
 *
 * @param accessToken  Access Token JWT firmado con RS256 (15 min)
 * @param tokenType    tipo de esquema de autorización ({@code "Bearer"})
 * @param expiresIn    segundos de vigencia del Access Token ({@code 900})
 * @param refreshToken Refresh Token criptográfico de 64 caracteres hexadecimales
 * @param user         datos básicos canónicos del usuario autenticado
 */
public record LoginResponse(
        String accessToken,
        String tokenType,
        long expiresIn,
        String refreshToken,
        UserSummary user
) {

    @Override
    public String toString() {
        return "LoginResponse[accessToken=[REDACTED], tokenType=" + tokenType
                + ", expiresIn=" + expiresIn
                + ", refreshToken=[REDACTED], userId=" + (user != null ? user.id() : null) + "]";
    }

    /**
     * Resumen público no sensible de la identidad autenticada conforme al modelo canónico (DT-04, DT-09, DT-13).
     *
     * @param id        identificador UUID del usuario
     * @param username  nombre de usuario canónico
     * @param nombres   nombres del servidor judicial
     * @param apellidos apellidos del servidor judicial
     * @param correo    correo electrónico registrado
     * @param roles     lista ordenada de roles RBAC asignados
     */
    public record UserSummary(
            UUID id,
            String username,
            String nombres,
            String apellidos,
            String correo,
            List<String> roles
    ) {
        public UserSummary {
            roles = roles != null ? List.copyOf(roles) : List.of();
        }

        @Override
        public String toString() {
            return "UserSummary[id=" + id + ", roles=" + roles + "]";
        }
    }
}
