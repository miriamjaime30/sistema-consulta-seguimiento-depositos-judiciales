package pe.gob.pj.ayacucho.judicial.security;

import java.io.Serializable;
import java.security.Principal;
import java.util.Objects;
import java.util.UUID;

/**
 * Principal de seguridad autenticado para Judicial Service.
 * <p>
 * Encapsula de forma inmutable y fuertemente tipada la identidad del usuario autenticado:
 * <ul>
 *   <li>{@code idUsuario}: UUID inmutable del usuario (derivado estrictamente del claim estándar 'sub' de JWT).</li>
 *   <li>{@code username}: Nombre de usuario institucional (derivado del claim 'username').</li>
 * </ul>
 * <p>
 * Implementa {@link Principal} garantizando que {@link #getName()} retorne deterministamente
 * la representación en cadena del UUID ({@code idUsuario.toString()}), manteniendo compatibilidad
 * retroactiva y eliminando colapsos de conversión numérica/alfanumérica.
 */
public record JudicialUserPrincipal(
        UUID idUsuario,
        String username
) implements Principal, Serializable {

    public JudicialUserPrincipal {
        Objects.requireNonNull(idUsuario, "idUsuario no puede ser nulo");
        Objects.requireNonNull(username, "username no puede ser nulo");
    }

    /**
     * Retorna el identificador UUID del usuario en formato String canónico.
     * Esto asegura que cualquier componente que invoque {@code Principal.getName()} o
     * {@code Authentication.getName()} obtenga de manera segura el UUID del usuario.
     */
    @Override
    public String getName() {
        return idUsuario.toString();
    }
}
