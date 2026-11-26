package pe.gob.pj.ayacucho.identity.service;

import java.time.Instant;
import java.util.UUID;

/**
 * Puerto de salida para la entrega de tokens de recuperación de contraseña por canal externo
 * institucional (RF-04).
 * <p>
 * Las implementaciones concretas jamás deben exponer el token en respuestas HTTP ni en logs
 * operativos de aplicación.
 */
public interface PasswordRecoveryDeliveryPort {

    void sendPasswordResetToken(UUID usuarioId, String correoDestino, String rawResetToken, Instant expiresAt);
}
