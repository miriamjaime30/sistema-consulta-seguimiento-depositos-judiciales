package pe.gob.pj.ayacucho.identity.dto.audit;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * DTO de respuesta sanitizado para la consulta administrativa de eventos de auditoría (RF-40).
 * Nunca expone contraseñas, hashes, JWT ni tokens de sesión o recuperación.
 */
public record AuditEventResponse(
        Long idAuditoria,
        UUID idUsuarioOperacion,
        String nombreUsuarioOperacion,
        String operacion,
        String entidad,
        String idEntidad,
        JsonNode detalles,
        String direccionIp,
        Instant fechaOperacion
) {
}
