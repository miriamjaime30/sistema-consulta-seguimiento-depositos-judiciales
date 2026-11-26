package pe.gob.pj.ayacucho.identity.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.gob.pj.ayacucho.identity.dto.request.ChangePasswordRequest;
import pe.gob.pj.ayacucho.identity.dto.request.PasswordRecoveryConfirmRequest;
import pe.gob.pj.ayacucho.identity.dto.request.PasswordRecoveryRequest;
import pe.gob.pj.ayacucho.identity.dto.response.PasswordRecoveryAcceptedResponse;
import pe.gob.pj.ayacucho.identity.security.UserPrincipal;
import pe.gob.pj.ayacucho.identity.service.PasswordRecoveryService;

import java.util.Objects;

/**
 * Controlador REST para recuperación de contraseña y cambio voluntario autenticado (RF-04).
 */
@RestController
@RequestMapping("/api/v1/auth")
public class PasswordRecoveryController {

    private static final String GENERIC_ACCEPTED_MESSAGE =
            "Si el correo electrónico se encuentra registrado y activo, recibirá instrucciones por el canal institucional configurado.";

    private final PasswordRecoveryService passwordRecoveryService;

    public PasswordRecoveryController(PasswordRecoveryService passwordRecoveryService) {
        this.passwordRecoveryService = Objects.requireNonNull(
                passwordRecoveryService, "passwordRecoveryService no puede ser nulo");
    }

    @PostMapping("/password-recovery/request")
    public ResponseEntity<PasswordRecoveryAcceptedResponse> requestPasswordRecovery(
            @Valid @RequestBody PasswordRecoveryRequest request,
            HttpServletRequest httpRequest) {
        String ip = httpRequest != null ? httpRequest.getRemoteAddr() : null;
        passwordRecoveryService.requestRecovery(request, ip);
        return ResponseEntity.accepted().body(new PasswordRecoveryAcceptedResponse(GENERIC_ACCEPTED_MESSAGE));
    }

    @PostMapping("/password-recovery/confirm")
    public ResponseEntity<Void> confirmPasswordRecovery(
            @Valid @RequestBody PasswordRecoveryConfirmRequest request,
            HttpServletRequest httpRequest) {
        String ip = httpRequest != null ? httpRequest.getRemoteAddr() : null;
        passwordRecoveryService.confirmRecovery(request, ip);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/change-password")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> changePassword(
            @Valid @RequestBody ChangePasswordRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new InsufficientAuthenticationException(
                    "Se requiere una sesión autenticada mediante JWT válido para cambiar la contraseña.");
        }
        String ip = httpRequest != null ? httpRequest.getRemoteAddr() : null;
        passwordRecoveryService.changePassword(principal.idUsuario(), request, ip);
        return ResponseEntity.noContent().build();
    }
}
