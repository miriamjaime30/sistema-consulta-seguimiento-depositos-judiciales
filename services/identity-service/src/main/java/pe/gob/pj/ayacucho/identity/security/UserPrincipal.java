package pe.gob.pj.ayacucho.identity.security;

import java.security.Principal;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Representación inmutable del usuario autenticado en el contexto de seguridad de Spring Security (RF-05, CA-05.4).
 *
 * <p>Contiene la información canónica extraída del Access Token JWT validado criptográficamente:
 * <ul>
 *   <li>{@code idUsuario}: UUID canónico del usuario (claim {@code sub}).</li>
 *   <li>{@code username}: Nombre de usuario normalizado (claim {@code username}).</li>
 *   <li>{@code correo}: Correo institucional o reservado RFC 2606 (claim {@code correo}).</li>
 *   <li>{@code roles}: Conjunto inmutable de nombres de roles (ej. {@code ADMINISTRADOR}).</li>
 *   <li>{@code authorities}: Conjunto inmutable de códigos de permisos (ej. {@code USUARIO_CREAR}).</li>
 * </ul>
 *
 * <p>Implementa {@link Principal} para interoperabilidad estándar con Spring MVC y {@code @AuthenticationPrincipal}.
 */
public record UserPrincipal(
        UUID idUsuario,
        String username,
        String correo,
        Set<String> roles,
        Set<String> authorities
) implements Principal {

    public UserPrincipal {
        Objects.requireNonNull(idUsuario, "idUsuario no puede ser nulo");
        Objects.requireNonNull(username, "username no puede ser nulo");
        Objects.requireNonNull(correo, "correo no puede ser nulo");
        roles = roles != null ? Set.copyOf(roles) : Collections.emptySet();
        authorities = authorities != null ? Set.copyOf(authorities) : Collections.emptySet();
    }

    @Override
    public String getName() {
        return username;
    }

    /**
     * Verifica si el usuario posee un rol específico.
     *
     * @param roleName nombre del rol (con o sin prefijo "ROLE_")
     * @return {@code true} si el usuario tiene el rol asignado
     */
    public boolean hasRole(String roleName) {
        if (roleName == null) {
            return false;
        }
        String cleanRole = roleName.startsWith("ROLE_") ? roleName.substring(5) : roleName;
        return roles.contains(cleanRole);
    }

    /**
     * Verifica si el usuario posee una autoridad o permiso específico.
     *
     * @param authority código del permiso o autoridad
     * @return {@code true} si el usuario tiene el permiso
     */
    public boolean hasAuthority(String authority) {
        if (authority == null) {
            return false;
        }
        return authorities.contains(authority);
    }
}
