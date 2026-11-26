package pe.gob.pj.ayacucho.identity.service;

import pe.gob.pj.ayacucho.identity.dto.request.ChangePasswordRequest;
import pe.gob.pj.ayacucho.identity.dto.request.PasswordRecoveryConfirmRequest;
import pe.gob.pj.ayacucho.identity.dto.request.PasswordRecoveryRequest;

import java.util.UUID;

/**
 * Contrato de servicio para la gestión segura de recuperación y actualización de contraseñas (RF-04).
 */
public interface PasswordRecoveryService {

    void requestRecovery(PasswordRecoveryRequest request, String clientIp);

    void confirmRecovery(PasswordRecoveryConfirmRequest request, String clientIp);

    void changePassword(UUID authenticatedUserId, ChangePasswordRequest request, String clientIp);
}
