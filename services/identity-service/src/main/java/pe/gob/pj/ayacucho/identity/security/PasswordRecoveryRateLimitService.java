package pe.gob.pj.ayacucho.identity.security;

/**
 * Servicio distribuido anti-abuso (rate limiting) para el flujo de recuperación de contraseñas
 * respaldado por Redis con política estricta Fail-Closed (RF-04).
 */
public interface PasswordRecoveryRateLimitService {

    void checkAndRecordRequest(String clientIp, String normalizedEmail);

    void checkAndRecordConfirm(String clientIp);
}
