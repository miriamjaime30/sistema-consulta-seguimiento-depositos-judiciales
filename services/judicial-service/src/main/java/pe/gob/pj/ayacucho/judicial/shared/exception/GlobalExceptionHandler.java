package pe.gob.pj.ayacucho.judicial.shared.exception;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Manejador global de excepciones para Judicial Service conforme a RFC 7807 (Problem Details).
 * Nunca expone trazas de pila ni datos sensibles (DNI, tokens, passwords) en las respuestas HTTP.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String ERROR_BASE_URI = "https://pj.ayacucho.gob.pe/errors/";

    // ── 404 Not Found ─────────────────────────────────────────────────────────

    @ExceptionHandler({
        ExpedienteNotFoundException.class,
        BeneficiarioNotFoundException.class,
        AsociacionNotFoundException.class,
        SolicitudNotFoundException.class,
        DepositoNotFoundException.class
    })
    public ResponseEntity<ProblemDetail> handleNotFound(RuntimeException ex, HttpServletRequest req) {
        log.debug("Recurso no encontrado: {}", ex.getMessage());
        return problem(HttpStatus.NOT_FOUND, "Recurso no encontrado", "not-found", ex.getMessage(), req);
    }

    // ── 409 Conflict ──────────────────────────────────────────────────────────

    @ExceptionHandler({
        AsociacionDuplicadaException.class,
        SolicitudDuplicadaException.class,
        DataIntegrityViolationException.class
    })
    public ResponseEntity<ProblemDetail> handleConflict(RuntimeException ex, HttpServletRequest req) {
        log.warn("Conflicto de integridad: {}", ex.getClass().getSimpleName());
        String mensaje = ex instanceof DataIntegrityViolationException
            ? "La operación infringe una restricción de integridad de datos"
            : ex.getMessage();
        return problem(HttpStatus.CONFLICT, "Conflicto de integridad", "conflict", mensaje, req);
    }

    // ── 422 Unprocessable Entity ───────────────────────────────────────────────

    @ExceptionHandler({
        AsociacionNoActivaException.class,
        AutoaprobacionException.class,
        EstadoInvalidoException.class,
        IllegalStateException.class,
        IllegalArgumentException.class
    })
    public ResponseEntity<ProblemDetail> handleBusinessRule(RuntimeException ex, HttpServletRequest req) {
        log.debug("Regla de negocio no cumplida: {}", ex.getMessage());
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Regla de negocio no cumplida", "business-rule", ex.getMessage(), req);
    }

    // ── 409 Optimistic Lock ────────────────────────────────────────────────────

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ProblemDetail> handleOptimisticLock(ObjectOptimisticLockingFailureException ex,
                                                              HttpServletRequest req) {
        log.warn("Conflicto de concurrencia (optimistic lock) en: {}", ex.getPersistentClassName());
        return problem(HttpStatus.CONFLICT, "Conflicto de concurrencia", "concurrency-conflict",
            "El recurso fue modificado por otra operación. Reintente la operación.", req);
    }

    // ── 400 Bad Request — Validación / JSON malformado ────────────────────────

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidation(MethodArgumentNotValidException ex,
                                                          HttpServletRequest req) {
        List<String> errores = ex.getBindingResult().getFieldErrors().stream()
            .map(FieldError::getDefaultMessage)
            .collect(Collectors.toList());
        ProblemDetail detail = createProblem(
            HttpStatus.BAD_REQUEST,
            "Datos de entrada inválidos",
            "validation-error",
            "Uno o más campos de la solicitud no cumplen las validaciones requeridas.",
            req
        );
        detail.setProperty("mensaje", "Datos de entrada inválidos");
        detail.setProperty("errores", errores);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(detail);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleUnreadableBody(HttpMessageNotReadableException ex,
                                                            HttpServletRequest req) {
        log.debug("Cuerpo JSON inválido en {}: {}", req != null ? req.getRequestURI() : "", ex.getClass().getSimpleName());
        return problem(HttpStatus.BAD_REQUEST, "Solicitud malformada", "malformed-request",
            "El cuerpo de la solicitud JSON es inválido o incompleto.", req);
    }

    // ── 401 Unauthorized ──────────────────────────────────────────────────────

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<ProblemDetail> handleBadCredentials(BadCredentialsException ex,
                                                              HttpServletRequest req) {
        return problem(HttpStatus.UNAUTHORIZED, "No autenticado", "unauthorized",
            "Credenciales inválidas o token no autorizado", req);
    }

    // ── 403 Forbidden ─────────────────────────────────────────────────────────

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(AccessDeniedException ex, HttpServletRequest req) {
        return problem(HttpStatus.FORBIDDEN, "Acceso denegado", "forbidden",
            "No tiene permiso para realizar esta operación", req);
    }

    // ── 500 Internal Server Error ─────────────────────────────────────────────

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleGeneric(Exception ex, HttpServletRequest req) {
        log.error("Error interno no controlado en {}: {}", req != null ? req.getRequestURI() : "", ex.getMessage(), ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Error interno del servidor", "internal-error",
            "Error interno del servidor. Contacte al administrador del sistema.", req);
    }

    // ── Helpers RFC 7807 ──────────────────────────────────────────────────────

    private ResponseEntity<ProblemDetail> problem(HttpStatus status, String title, String typeSlug,
                                                  String mensaje, HttpServletRequest req) {
        ProblemDetail detail = createProblem(status, title, typeSlug, mensaje, req);
        detail.setProperty("mensaje", mensaje);
        return ResponseEntity.status(status)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(detail);
    }

    private ProblemDetail createProblem(HttpStatus status, String title, String typeSlug,
                                        String detailMessage, HttpServletRequest req) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detailMessage);
        problem.setTitle(title);
        problem.setType(URI.create(ERROR_BASE_URI + typeSlug));
        if (req != null && req.getRequestURI() != null && !req.getRequestURI().isBlank()) {
            problem.setInstance(URI.create(req.getRequestURI()));
        }
        problem.setProperty("timestamp", Instant.now().toString());
        return problem;
    }
}
