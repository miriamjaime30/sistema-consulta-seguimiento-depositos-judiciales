package pe.gob.pj.ayacucho.identity.exception;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;

/**
 * Manejador global centralizado de excepciones con respuestas uniformes RFC 7807 (Problem Details).
 * Conforme a TASK-ID-15, TASK-ID-18, RNF-SEC-06 y RNF-INT-02.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String ERROR_TYPE_BASE = "urn:pj-ayacucho:problem:";

    @ExceptionHandler(UserNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleUserNotFound(UserNotFoundException ex, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.NOT_FOUND, "user-not-found", "Usuario no encontrado", ex.getMessage(), request);
    }

    @ExceptionHandler(RoleNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleRoleNotFound(RoleNotFoundException ex, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.NOT_FOUND, "role-not-found", "Rol no encontrado", ex.getMessage(), request);
    }

    @ExceptionHandler(UserAlreadyExistsException.class)
    public ResponseEntity<ProblemDetail> handleUserAlreadyExists(UserAlreadyExistsException ex, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.CONFLICT, "user-already-exists", "Conflicto de unicidad de usuario", ex.getMessage(), request);
    }

    @ExceptionHandler(BusinessRuleException.class)
    public ResponseEntity<ProblemDetail> handleBusinessRule(BusinessRuleException ex, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.CONFLICT, "business-rule-violation", "Violación de regla de negocio", ex.getMessage(), request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN,
                "No cuenta con los privilegios requeridos para acceder a este recurso.");
        problem.setType(URI.create("https://pj.ayacucho.gob.pe/errors/forbidden"));
        problem.setTitle("Acceso denegado");
        if (request != null && request.getRequestURI() != null) {
            problem.setInstance(URI.create(request.getRequestURI()));
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<ProblemDetail> handleNoResourceFound(org.springframework.web.servlet.resource.NoResourceFoundException ex, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setType(URI.create(ERROR_TYPE_BASE + "resource-not-found"));
        problem.setTitle("Recurso no encontrado");
        if (request != null && request.getRequestURI() != null) {
            problem.setInstance(URI.create(request.getRequestURI()));
        }
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler(AccountDisabledException.class)
    public ResponseEntity<ProblemDetail> handleAccountDisabled(AccountDisabledException ex, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.FORBIDDEN, "account-disabled", "Cuenta inactiva", ex.getMessage(), request);
    }

    @ExceptionHandler(AccountLockedException.class)
    public ResponseEntity<ProblemDetail> handleAccountLocked(AccountLockedException ex, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.LOCKED, "account-locked", "Cuenta bloqueada temporalmente", ex.getMessage(), request);
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    public ResponseEntity<ProblemDetail> handleInvalidCredentials(InvalidCredentialsException ex, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.UNAUTHORIZED, "invalid-credentials", "Credenciales inválidas", ex.getMessage(), request);
    }

    @ExceptionHandler(DistributedProtectionUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleRedisUnavailable(DistributedProtectionUnavailableException ex, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.SERVICE_UNAVAILABLE, "service-unavailable", "Servicio no disponible", ex.getMessage(), request);
    }

    @ExceptionHandler(InvalidRecoveryTokenException.class)
    public ResponseEntity<ProblemDetail> handleInvalidRecoveryToken(
            InvalidRecoveryTokenException ex,
            HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "invalid-recovery-token",
                "Token de recuperación inválido", ex.getMessage(), request);
    }

    @ExceptionHandler(RecoveryRateLimitExceededException.class)
    public ResponseEntity<ProblemDetail> handleRecoveryRateLimit(
            RecoveryRateLimitExceededException ex,
            HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.TOO_MANY_REQUESTS, "recovery-rate-limit-exceeded",
                "Límite de solicitudes excedido", ex.getMessage(), request);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        Map<String, String> errors = new HashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            errors.put(fieldError.getField(), fieldError.getDefaultMessage());
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Los datos enviados en la solicitud son inválidos.");
        problem.setType(URI.create(ERROR_TYPE_BASE + "invalid-request"));
        problem.setTitle("Solicitud inválida");
        problem.setProperty("invalidParams", errors);
        if (request != null && request.getRequestURI() != null) {
            problem.setInstance(URI.create(request.getRequestURI()));
        }
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleMalformedJson(HttpMessageNotReadableException ex, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "invalid-request", "Solicitud inválida",
                "El cuerpo de la solicitud tiene un formato JSON inválido o ilegible.", request);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex,
            HttpServletRequest request) {
        String paramName = ex.getName();
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "invalid-parameter", "Parámetro inválido",
                "Formato inválido para el parámetro '" + paramName + "'.", request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetail> handleIllegalArgument(IllegalArgumentException ex, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "invalid-parameter", "Parámetro inválido", ex.getMessage(), request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleGenericException(Exception ex, HttpServletRequest request) {
        log.error("Error no controlado capturado por GlobalExceptionHandler (tipo={}): {}",
                ex.getClass().getSimpleName(), ex.getMessage());
        return buildProblemResponse(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "Error interno del servidor",
                "Ocurrió un error interno al procesar la solicitud.", request);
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
}
