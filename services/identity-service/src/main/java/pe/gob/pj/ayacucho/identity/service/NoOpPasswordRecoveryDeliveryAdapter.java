package pe.gob.pj.ayacucho.identity.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/**
 * Adaptador productivo por defecto cuando no existe un canal externo SMTP/mensajería
 * institucional configurado para recuperación de contraseñas (RF-04).
 * <p>
 * Cumplimiento estricto de seguridad (RNF-SEC-06): nunca inventa SMTP ni registra el token
 * de recuperación ni el correo electrónico completo en logs.
 */
@Component
@ConditionalOnMissingBean(PasswordRecoveryDeliveryPort.class)
public class NoOpPasswordRecoveryDeliveryAdapter implements PasswordRecoveryDeliveryPort {

    private static final Logger log = LoggerFactory.getLogger(NoOpPasswordRecoveryDeliveryAdapter.class);

    @Override
    public void sendPasswordResetToken(
            UUID usuarioId,
            String correoDestino,
            String rawResetToken,
            Instant expiresAt) {
        log.warn("Canal institucional de entrega de recuperación de contraseña no configurado " +
                "(NoOp adapter activo) para usuario={} con expiración={}", usuarioId, expiresAt);
    }
}
