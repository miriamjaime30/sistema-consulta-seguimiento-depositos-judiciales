package pe.gob.pj.ayacucho.identity.service;

import java.util.UUID;

/**
 * Servicio para el registro de auditoría local inmutable de identity-service (AC-01, RF-38, TASK-ID-13, TASK-ID-15).
 * <p>
 * Regla estricta de seguridad (RNF-SEC-06):
 * Jamás registra contraseñas, hashes criptográficos, JWT, refresh tokens, tokens de recuperación ni secretos en 'detalles'.
 */
public interface AuditoriaIdentityService {

    /**
     * Registra un evento de auditoría dentro de la transacción activa ({@code REQUIRED}).
     * Si el guardado falla, aborta la operación padre preservando consistencia transaccional (AC-01).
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

    /**
     * Registra un evento de seguridad en una transacción independiente ({@code REQUIRES_NEW}),
     * garantizando su persistencia en {@code auditoria_identity} incluso cuando la operación padre
     * lance una excepción de seguridad o revierta su transacción (RF-38).
     */
    void registrarEventoIndependiente(
            UUID idUsuarioOperacion,
            String nombreUsuarioOperacion,
            String operacion,
            String entidad,
            String idEntidad,
            Object detalles,
            String direccionIp
    );
}
