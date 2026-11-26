package pe.gob.pj.ayacucho.identity.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.gob.pj.ayacucho.identity.dto.request.LoginRequest;
import pe.gob.pj.ayacucho.identity.dto.request.LogoutRequest;
import pe.gob.pj.ayacucho.identity.dto.request.RefreshTokenRequest;
import pe.gob.pj.ayacucho.identity.dto.response.LoginResponse;
import pe.gob.pj.ayacucho.identity.dto.response.TokenResponse;
import pe.gob.pj.ayacucho.identity.exception.AccountDisabledException;
import pe.gob.pj.ayacucho.identity.exception.AccountLockedException;
import pe.gob.pj.ayacucho.identity.exception.DistributedProtectionUnavailableException;
import pe.gob.pj.ayacucho.identity.exception.InvalidCredentialsException;
import pe.gob.pj.ayacucho.identity.exception.InvalidTokenException;
import pe.gob.pj.ayacucho.identity.exception.TokenCompromisedException;
import pe.gob.pj.ayacucho.identity.security.TokenService;
import pe.gob.pj.ayacucho.identity.security.UserPrincipal;
import pe.gob.pj.ayacucho.identity.service.AuthenticationService;

import java.net.URI;
import java.util.Objects;

/**
 * Controlador REST para los endpoints públicos de autenticación, rotación y cierre de sesión
 * del microservicio de identidad (TASK-ID-11, RF-01, RF-02, RF-03, {@code design.md} §4.1).
 * <p>
 * Incluye manejo local mínimo de excepciones mediante {@link ProblemDetail} (RFC 7807)
 * acotado exclusivamente a este controlador mientras {@code GlobalExceptionHandler}
 * se implementa de manera transversal en {@code TASK-ID-18}.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private static final int MAX_IP_LENGTH = 45;
    private static final int MAX_USER_AGENT_LENGTH = 255;

    private static final String ERROR_TYPE_BASE = "https://pj.ayacucho.gob.pe/errors/";
    private static final String INVALID_CREDENTIALS_DETAIL =
            "Nombre de usuario o contraseña incorrectos.";
    private static final String ACCOUNT_DISABLED_DETAIL =
            "La cuenta de usuario se encuentra inactiva.";
    private static final String ACCOUNT_LOCKED_DETAIL =
            "La cuenta se encuentra bloqueada temporalmente por múltiples intentos fallidos.";
    private static final String SERVICE_UNAVAILABLE_DETAIL =
            "El servicio de autenticación no se encuentra disponible temporalmente debido a indisponibilidad del servicio de protección distribuida.";

    private final AuthenticationService authenticationService;
    private final TokenService tokenService;

    public AuthController(AuthenticationService authenticationService, TokenService tokenService) {
        this.authenticationService = Objects.requireNonNull(
                authenticationService, "authenticationService no puede ser nulo");
        this.tokenService = Objects.requireNonNull(
                tokenService, "tokenService no puede ser nulo");
    }

    /**
     * Inicia sesión validando credenciales con Argon2id y protección contra fuerza bruta en Redis.
     */
    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest servletRequest) {
        LoginResponse response = authenticationService.login(
                request,
                extractClientIp(servletRequest),
                extractUserAgent(servletRequest)
        );
        return ResponseEntity.ok(response);
    }

    /**
     * Renueva la sesión rotando de manera atómica el Refresh Token en PostgreSQL.
     */
    @PostMapping("/refresh")
    public ResponseEntity<TokenResponse> refresh(
            @Valid @RequestBody RefreshTokenRequest request,
            HttpServletRequest servletRequest) {
        TokenResponse response = authenticationService.refresh(
                request,
                extractClientIp(servletRequest),
                extractUserAgent(servletRequest)
        );
        return ResponseEntity.ok(response);
    }

    /**
     * Cierra sesión revocando únicamente un Refresh Token perteneciente al usuario autenticado
     * en PostgreSQL y retornando HTTP 204 No Content sin cuerpo (TASK-RBAC-02 §2.5).
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @Valid @RequestBody LogoutRequest request,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest servletRequest) {
        if (principal == null || principal.idUsuario() == null) {
            throw new InsufficientAuthenticationException(
                    "Acceso denegado: se requiere un token de acceso válido para cerrar sesión.");
        }
        tokenService.revokeTokenForUser(request.refreshToken(), principal.idUsuario(), extractClientIp(servletRequest));
        return ResponseEntity.noContent().build();
    }

    // ── Manejo local mínimo RFC 7807 (previo a TASK-ID-18 GlobalExceptionHandler) ──

    @ExceptionHandler(InvalidCredentialsException.class)
    public ResponseEntity<ProblemDetail> handleInvalidCredentials(
            InvalidCredentialsException ex, HttpServletRequest request) {
        return buildProblemResponse(
                HttpStatus.UNAUTHORIZED,
                "invalid-credentials",
                "Credenciales inválidas",
                INVALID_CREDENTIALS_DETAIL,
                request
        );
    }

    @ExceptionHandler({InvalidTokenException.class, TokenCompromisedException.class})
    public ResponseEntity<ProblemDetail> handleInvalidOrCompromisedToken(
            RuntimeException ex, HttpServletRequest request) {
        return buildProblemResponse(
                HttpStatus.UNAUTHORIZED,
                "invalid-token",
                "Token inválido",
                "El token de refresco es inválido, ha expirado o ha sido revocado.",
                request
        );
    }

    @ExceptionHandler(AccountDisabledException.class)
    public ResponseEntity<ProblemDetail> handleAccountDisabled(
            AccountDisabledException ex, HttpServletRequest request) {
        return buildProblemResponse(
                HttpStatus.FORBIDDEN,
                "account-disabled",
                "Cuenta inactiva",
                ACCOUNT_DISABLED_DETAIL,
                request
        );
    }

    @ExceptionHandler(AccountLockedException.class)
    public ResponseEntity<ProblemDetail> handleAccountLocked(
            AccountLockedException ex, HttpServletRequest request) {
        return buildProblemResponse(
                HttpStatus.LOCKED,
                "account-locked",
                "Cuenta bloqueada",
                ACCOUNT_LOCKED_DETAIL,
                request
        );
    }

    @ExceptionHandler(DistributedProtectionUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleRedisUnavailable(
            DistributedProtectionUnavailableException ex, HttpServletRequest request) {
        return buildProblemResponse(
                HttpStatus.SERVICE_UNAVAILABLE,
                "service-unavailable",
                "Servicio no disponible",
                SERVICE_UNAVAILABLE_DETAIL,
                request
        );
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidationException(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        return buildProblemResponse(
                HttpStatus.BAD_REQUEST,
                "invalid-request",
                "Solicitud inválida",
                "Los datos de la solicitud son inválidos o están incompletos.",
                request
        );
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleMalformedJson(
            HttpMessageNotReadableException ex, HttpServletRequest request) {
        return buildProblemResponse(
                HttpStatus.BAD_REQUEST,
                "invalid-request",
                "Solicitud inválida",
                "El cuerpo de la solicitud tiene un formato JSON inválido o ilegible.",
                request
        );
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ProblemDetail> handleUnauthenticated(
            AuthenticationException ex, HttpServletRequest request) {
        return buildProblemResponse(
                HttpStatus.UNAUTHORIZED,
                "unauthorized",
                "No autenticado",
                "Acceso denegado: se requiere un token de acceso válido para acceder a este recurso.",
                request
        );
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(
            AccessDeniedException ex, HttpServletRequest request) {
        return buildProblemResponse(
                HttpStatus.FORBIDDEN,
                "forbidden",
                "Acceso denegado",
                "No cuenta con los privilegios requeridos para revocar esta sesión.",
                request
        );
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<ProblemDetail> handleUnexpectedInternalError(
            RuntimeException ex, HttpServletRequest request) {
        log.error("Error interno no controlado en endpoint de autenticación (tipo={})",
                ex.getClass().getSimpleName());
        return buildProblemResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "internal-error",
                "Error interno del servidor",
                "Ocurrió un error interno al procesar la solicitud.",
                request
        );
    }

    private ResponseEntity<ProblemDetail> buildProblemResponse(
            HttpStatus status,
            String errorSlug,
            String title,
            String detail,
            HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(ERROR_TYPE_BASE + errorSlug));
        problem.setTitle(title);
        if (request != null && request.getRequestURI() != null) {
            problem.setInstance(URI.create(request.getRequestURI()));
        }
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    private String extractClientIp(HttpServletRequest request) {
        if (request == null || request.getRemoteAddr() == null) {
            return null;
        }
        String ip = request.getRemoteAddr().trim();
        if (ip.isEmpty()) {
            return null;
        }
        return ip.length() > MAX_IP_LENGTH ? ip.substring(0, MAX_IP_LENGTH) : ip;
    }

    private String extractUserAgent(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String userAgent = request.getHeader("User-Agent");
        if (userAgent == null || userAgent.trim().isEmpty()) {
            return null;
        }
        return userAgent.length() > MAX_USER_AGENT_LENGTH
                ? userAgent.substring(0, MAX_USER_AGENT_LENGTH)
                : userAgent;
    }
}
