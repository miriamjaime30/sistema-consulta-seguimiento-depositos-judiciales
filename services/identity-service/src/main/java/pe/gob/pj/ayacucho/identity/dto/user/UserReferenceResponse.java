package pe.gob.pj.ayacucho.identity.dto.user;

import java.util.UUID;

/**
 * TASK-UX-03 (H): referencia legible de un usuario interno para la trazabilidad de operaciones judiciales.
 *
 * <p>TASK-UX-03C (D3): expone solo el nombre para mostrar del actor de un evento. No incluye el nombre de usuario
 * (credencial de inicio de sesión), correo, roles, estado ni otros datos personales.
 *
 * @param idUsuario       identificador del usuario (lo usa el cliente para relacionar la respuesta; no se muestra)
 * @param nombreCompleto  nombres y apellidos registrados; null si el usuario no tiene nombre registrado
 */
public record UserReferenceResponse(
        UUID idUsuario,
        String nombreCompleto
) {
}
