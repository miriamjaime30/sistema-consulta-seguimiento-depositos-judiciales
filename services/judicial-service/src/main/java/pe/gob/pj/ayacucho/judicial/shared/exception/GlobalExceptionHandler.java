package pe.gob.pj.ayacucho.judicial.shared.exception;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Manejador global de excepciones para Judicial Service.
 * Nunca expone trazas de pila ni datos sensibles (DNI, tokens, passwords) en las respuestas HTTP.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    // ── 404 Not Found ─────────────────────────────────────────────────────────

    @ExceptionHandler({
        ExpedienteNotFoundException.class,
        BeneficiarioNotFoundException.class,
        SolicitudNotFoundException.class,
        DepositoNotFoundException.class
    })
    public ResponseEntity<Map<String, Object>> handleNotFound(RuntimeException ex, HttpServletRequest req) {
        log.debug("Recurso no encontrado: {}", ex.getMessage());
        return error(HttpStatus.NOT_FOUND, ex.getMessage(), req.getRequestURI());
    }

    // ── 409 Conflict ──────────────────────────────────────────────────────────

    @ExceptionHandler({
        AsociacionDuplicadaException.class,
        DataIntegrityViolationException.class
    })
    public ResponseEntity<Map<String, Object>> handleConflict(RuntimeException ex, HttpServletRequest req) {
        log.warn("Conflicto de integridad: {}", ex.getClass().getSimpleName());
        String mensaje = ex instanceof DataIntegrityViolationException
            ? "La operación infringe una restricción de integridad de datos"
            : ex.getMessage();
        return error(HttpStatus.CONFLICT, mensaje, req.getRequestURI());
    }

    // ── 422 Unprocessable Entity ───────────────────────────────────────────────

    @ExceptionHandler({
        AsociacionNoActivaException.class,
        AutoaprobacionException.class,
        EstadoInvalidoException.class,
        IllegalStateException.class,
        IllegalArgumentException.class
    })
    public ResponseEntity<Map<String, Object>> handleBusinessRule(RuntimeException ex, HttpServletRequest req) {
        log.debug("Regla de negocio no cumplida: {}", ex.getMessage());
        return error(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), req.getRequestURI());
    }

    // ── 409 Optimistic Lock ────────────────────────────────────────────────────

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<Map<String, Object>> handleOptimisticLock(ObjectOptimisticLockingFailureException ex,
                                                                     HttpServletRequest req) {
        log.warn("Conflicto de concurrencia (optimistic lock) en: {}", ex.getPersistentClassName());
        return error(HttpStatus.CONFLICT,
            "El recurso fue modificado por otra operación. Reintente la operación.",
            req.getRequestURI());
    }

    // ── 400 Bad Request — Validación de Bean Validation ──────────────────────

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex,
                                                                 HttpServletRequest req) {
        List<String> errores = ex.getBindingResult().getFieldErrors().stream()
            .map(FieldError::getDefaultMessage)
            .collect(Collectors.toList());
        Map<String, Object> body = baseError(HttpStatus.BAD_REQUEST, "Datos de entrada inválidos", req.getRequestURI());
        body.put("errores", errores);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    // ── 401 Unauthorized ──────────────────────────────────────────────────────

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<Map<String, Object>> handleBadCredentials(BadCredentialsException ex,
                                                                     HttpServletRequest req) {
        return error(HttpStatus.UNAUTHORIZED, "Credenciales inválidas o token no autorizado", req.getRequestURI());
    }

    // ── 403 Forbidden ─────────────────────────────────────────────────────────

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDenied(AccessDeniedException ex, HttpServletRequest req) {
        return error(HttpStatus.FORBIDDEN, "No tiene permiso para realizar esta operación", req.getRequestURI());
    }

    // ── 500 Internal Server Error ─────────────────────────────────────────────

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleGeneric(Exception ex, HttpServletRequest req) {
        log.error("Error interno no controlado en {}: {}", req.getRequestURI(), ex.getMessage(), ex);
        return error(HttpStatus.INTERNAL_SERVER_ERROR,
            "Error interno del servidor. Contacte al administrador del sistema.",
            req.getRequestURI());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String mensaje, String path) {
        return ResponseEntity.status(status).body(baseError(status, mensaje, path));
    }

    private Map<String, Object> baseError(HttpStatus status, String mensaje, String path) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("mensaje", mensaje);
        body.put("path", path);
        return body;
    }
}
