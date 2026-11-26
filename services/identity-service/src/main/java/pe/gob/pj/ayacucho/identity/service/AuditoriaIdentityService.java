package pe.gob.pj.ayacucho.identity.service;

import java.util.UUID;

/**
 * Servicio para el registro de auditoría local inmutable de identity-service (AC-01, TASK-ID-13, TASK-ID-15).
 * <p>
 * Regla estricta de seguridad (RNF-SEC-06):
 * Jamás registra contraseñas, hashes criptográficos, tokens ni secretos en el campo 'detalles'.
 */
public interface AuditoriaIdentityService {

    /**
     * Registra un evento de auditoría en la tabla técnica 'auditoria_identity'.
     *
     * @param idUsuarioOperacion     UUID del usuario que realiza la operación (puede ser null para eventos del sistema)
     * @param nombreUsuarioOperacion username del usuario que realiza la operación
     * @param operacion              código de la operación (ej. USUARIO_CREADO, USUARIO_MODIFICADO, etc.)
     * @param entidad                nombre de la entidad afectada (ej. usuario, rol)
     * @param idEntidad              identificador en texto de la entidad afectada
     * @param detalles               objeto o mapa con detalles estructurados (será serializado a JSONB sanitizado)
     * @param direccionIp            dirección IP origen de la petición
     */
    void registrarEvento(
            UUID idUsuarioOperacion,
            String nombreUsuarioOperacion,
            String operacion,
            String entidad,
            String idEntidad,
            Object detalles,
            String direccionIp
    );
}
