package pe.gob.pj.ayacucho.judicial.security;

import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;

import java.util.UUID;

/**
 * Utilidad centralizada para extracción tipada y segura de la identidad del usuario autenticado.
 * <p>
 * Reglas de seguridad implementadas:
 * <ul>
 *   <li>Extracción determinista del UUID del usuario sin delegar conversiones manuales a controladores.</li>
 *   <li>Rechazo controlado mediante {@link BadCredentialsException} ante ausencias o formatos inválidos,
 *       previniendo HTTP 500 y garantizando respuestas HTTP 401.</li>
 *   <li>Prohibición estricta de identidades ficticias, UUIDs vacíos o fallbacks a ceros.</li>
 *   <li>Compatibilidad transparente si el contexto contiene un mock con UUID en {@code auth.getName()}.</li>
 * </ul>
 */
public final class SecurityContextUtil {

    private SecurityContextUtil() {
    }

    /**
     * Extrae el identificador UUID inmutable del usuario autenticado en la solicitud actual.
     *
     * @param auth objeto de autenticación de Spring Security
     * @return identificador UUID verificado
     * @throws BadCredentialsException si no hay autenticación, el principal es inválido o no posee un UUID válido
     */
    public static UUID getAuthenticatedUserId(Authentication auth) {
        if (auth == null || !auth.isAuthenticated()) {
            throw new BadCredentialsException("No existe una sesión autenticada válida en el contexto de seguridad");
        }

        Object principal = auth.getPrincipal();
        if (principal instanceof JudicialUserPrincipal userPrincipal) {
            return userPrincipal.idUsuario();
        }

        // Compatibilidad con mocks de prueba o invocaciones donde auth.getName() es un UUID válido
        String name = auth.getName();
        if (name != null && !name.isBlank()) {
            try {
                return UUID.fromString(name.trim());
            } catch (IllegalArgumentException e) {
                throw new BadCredentialsException(
                        "El identificador de usuario autenticado no posee formato UUID válido: " + name
                );
            }
        }

        throw new BadCredentialsException("Identificador UUID no encontrado en el contexto de autenticación");
    }

    /**
     * Extrae el nombre de usuario (username) institucional del usuario autenticado.
     *
     * @param auth objeto de autenticación de Spring Security
     * @return nombre de usuario
     * @throws BadCredentialsException si no hay autenticación válida
     */
    public static String getAuthenticatedUsername(Authentication auth) {
        if (auth == null || !auth.isAuthenticated()) {
            throw new BadCredentialsException("No existe una sesión autenticada válida en el contexto de seguridad");
        }

        Object principal = auth.getPrincipal();
        if (principal instanceof JudicialUserPrincipal userPrincipal) {
            return userPrincipal.username();
        }

        return auth.getName() != null ? auth.getName() : "desconocido";
    }

    /**
     * Obtiene el {@link JudicialUserPrincipal} completo del usuario autenticado.
     *
     * @param auth objeto de autenticación
     * @return instancia de {@link JudicialUserPrincipal}
     * @throws BadCredentialsException si no hay autenticación válida
     */
    public static JudicialUserPrincipal getPrincipal(Authentication auth) {
        if (auth == null || !auth.isAuthenticated()) {
            throw new BadCredentialsException("No existe una sesión autenticada válida en el contexto de seguridad");
        }

        if (auth.getPrincipal() instanceof JudicialUserPrincipal userPrincipal) {
            return userPrincipal;
        }

        UUID idUsuario = getAuthenticatedUserId(auth);
        String username = getAuthenticatedUsername(auth);
        return new JudicialUserPrincipal(idUsuario, username);
    }
}
