package pe.gob.pj.ayacucho.judicial.shared.exception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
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
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import pe.gob.pj.ayacucho.judicial.report.service.ReporteConcurrenciaExcedidaException;
import pe.gob.pj.ayacucho.judicial.report.service.ReporteLimiteExcedidoException;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Manejador global de excepciones para Judicial Service conforme a RFC 7807 (Problem Details).
 * Nunca expone trazas de pila ni datos sensibles (DNI, tokens, passwords) en las respuestas HTTP.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String ERROR_BASE_URI = "https://pj.ayacucho.gob.pe/errors/";
    private static final Pattern SAFE_PARAM_NAME = Pattern.compile("^[a-zA-Z0-9_.-]{1,64}$");

    // ── 404 Not Found ─────────────────────────────────────────────────────────

    @ExceptionHandler({
        ExpedienteNotFoundException.class,
        BeneficiarioNotFoundException.class,
        AsociacionNotFoundException.class,
        SolicitudNotFoundException.class,
        DepositoNotFoundException.class,
        RecursoBeneficiarioNotFoundException.class
    })
    public ResponseEntity<ProblemDetail> handleNotFound(RuntimeException ex, HttpServletRequest req) {
        log.debug("Recurso no encontrado: {}", ex.getMessage());
        return problem(HttpStatus.NOT_FOUND, "Recurso no encontrado", "not-found", ex.getMessage(), req);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ProblemDetail> handleNoResourceFound(NoResourceFoundException ex, HttpServletRequest req) {
        log.debug("Ruta inexistente: {}", req != null ? req.getRequestURI() : "");
        return problem(HttpStatus.NOT_FOUND, "Recurso no encontrado", "not-found",
            "El recurso solicitado no existe.", req);
    }

    // ── 409 Conflict ──────────────────────────────────────────────────────────

    @ExceptionHandler({
        AsociacionDuplicadaException.class,
        SolicitudDuplicadaException.class,
        BeneficiarioYaVinculadoException.class,
        UsuarioYaVinculadoException.class,
        DataIntegrityViolationException.class
    })
    public ResponseEntity<ProblemDetail> handleConflict(RuntimeException ex, HttpServletRequest req) {
        log.warn("Conflicto de integridad: {}", ex.getClass().getSimpleName());
        String mensaje = resolveConflictMessage(ex);
        return problem(HttpStatus.CONFLICT, "Conflicto de integridad", "conflict", mensaje, req);
    }

    private String resolveConflictMessage(RuntimeException ex) {
        if (!(ex instanceof DataIntegrityViolationException dive)) {
            return ex.getMessage();
        }
        String raw = dive.getMostSpecificCause() != null ? dive.getMostSpecificCause().getMessage() : null;
        if (raw != null) {
            String lower = raw.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("uq_solicitud_deposito_abierta")) {
                return "Ya existe una solicitud abierta (PENDIENTE u OBSERVADA) de modificación o anulación para el depósito indicado.";
            }
            if (lower.contains("uq_solicitud_revocacion_abierta")) {
                return "Ya existe una solicitud de revocación abierta para la asociación indicada.";
            }
        }
        if (PostgresUniqueConflictDetector.isDepositoNumeroUniqueViolation(dive)) {
            return "Ya existe un depósito registrado con el número indicado.";
        }
        if (PostgresUniqueConflictDetector.isBeneficiarioUsuarioUniqueViolation(dive)) {
            return "La cuenta de usuario indicada ya se encuentra vinculada a otro beneficiario.";
        }
        return "La operación infringe una restricción de integridad de datos";
    }

    // ── 422 Unprocessable Entity ───────────────────────────────────────────────

    @ExceptionHandler({
        AsociacionNoActivaException.class,
        AutoaprobacionException.class,
        EstadoInvalidoException.class,
        UsuarioDestinoInvalidoException.class,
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
        return badRequestValidation(
            "Datos de entrada inválidos",
            "validation-error",
            "Uno o más campos de la solicitud no cumplen las validaciones requeridas.",
            "Datos de entrada inválidos",
            errores,
            req
        );
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> handleConstraintViolation(ConstraintViolationException ex,
                                                                   HttpServletRequest req) {
        List<String> errores = ex.getConstraintViolations().stream()
            .map(this::formatConstraintViolation)
            .sorted()
            .collect(Collectors.toList());
        if (errores.isEmpty()) {
            errores = List.of("Uno o más parámetros de la solicitud no cumplen las validaciones requeridas.");
        }
        log.debug("Violación de restricción en {}: {} error(es)", req != null ? req.getRequestURI() : "", errores.size());
        return badRequestValidation(
            "Parámetros de entrada inválidos",
            "validation-error",
            "Uno o más parámetros de la solicitud no cumplen las validaciones requeridas.",
            "Parámetros de entrada inválidos",
            errores,
            req
        );
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ProblemDetail> handleHandlerMethodValidation(HandlerMethodValidationException ex,
                                                                         HttpServletRequest req) {
        List<String> errores = ex.getAllValidationResults().stream()
            .flatMap(result -> {
                String param = sanitizeParamName(result.getMethodParameter().getParameterName());
                return result.getResolvableErrors().stream()
                    .map(MessageSourceResolvable::getDefaultMessage)
                    .filter(msg -> msg != null && !msg.isBlank())
                    .map(msg -> param + ": " + msg);
            })
            .sorted()
            .collect(Collectors.toList());
        if (errores.isEmpty()) {
            errores = List.of("Uno o más parámetros de la solicitud no cumplen las validaciones requeridas.");
        }
        log.debug("Error de validación de parámetros en {}: {} error(es)", req != null ? req.getRequestURI() : "", errores.size());
        return badRequestValidation(
            "Parámetros de entrada inválidos",
            "validation-error",
            "Uno o más parámetros de la solicitud no cumplen las validaciones requeridas.",
            "Parámetros de entrada inválidos",
            errores,
            req
        );
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> handleTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                            HttpServletRequest req) {
        String param = sanitizeParamName(ex.getName());
        String mensaje = "El parámetro '" + param + "' tiene un tipo o valor inválido.";
        log.debug("Parámetro con tipo inválido en {}: param={}", req != null ? req.getRequestURI() : "", param);
        return badRequestValidation(
            "Parámetro de consulta inválido",
            "invalid-parameter",
            mensaje,
            mensaje,
            List.of(mensaje),
            req
        );
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleUnreadableBody(HttpMessageNotReadableException ex,
                                                            HttpServletRequest req) {
        log.debug("Cuerpo JSON inválido en {}: {}", req != null ? req.getRequestURI() : "", ex.getClass().getSimpleName());
        return problem(HttpStatus.BAD_REQUEST, "Solicitud malformada", "malformed-request",
            "El cuerpo de la solicitud JSON es inválido o incompleto.", req);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ProblemDetail> handleMissingServletRequestParameter(
            MissingServletRequestParameterException ex,
            HttpServletRequest req) {
        String param = sanitizeParamName(ex.getParameterName());
        String mensaje = "El parámetro obligatorio '" + param + "' es requerido.";
        log.debug("Parámetro obligatorio ausente en {}: param={}", req != null ? req.getRequestURI() : "", param);
        return badRequestValidation(
            "Parámetro de consulta obligatorio ausente",
            "missing-parameter",
            mensaje,
            mensaje,
            List.of(mensaje),
            req
        );
    }

    @ExceptionHandler(InvalidQueryParameterException.class)
    public ResponseEntity<ProblemDetail> handleInvalidQueryParameter(InvalidQueryParameterException ex,
                                                                     HttpServletRequest req) {
        String msg = ex.getMessage() != null && !ex.getMessage().isBlank()
                ? ex.getMessage()
                : "Parámetro de consulta inválido.";
        return badRequestValidation(
            "Parámetro de consulta inválido",
            "invalid-parameter",
            msg,
            msg,
            List.of(msg),
            req
        );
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

    @ExceptionHandler(BeneficiarioNoVinculadoException.class)
    public ResponseEntity<ProblemDetail> handleBeneficiarioNoVinculado(BeneficiarioNoVinculadoException ex,
                                                                        HttpServletRequest req) {
        return problem(HttpStatus.FORBIDDEN, "Acceso denegado", "forbidden", ex.getMessage(), req);
    }

    // ── 503 Service Unavailable ───────────────────────────────────────────────

    @ExceptionHandler(IdentityServiceUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleIdentityUnavailable(IdentityServiceUnavailableException ex,
                                                                   HttpServletRequest req) {
        log.warn("Fallo fail-closed de servicio dependiente en {}: {}",
                req != null ? req.getRequestURI() : "", ex.getMessage());
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Servicio no disponible", "service-unavailable",
                ex.getMessage(), req);
    }

    @ExceptionHandler(ReporteLimiteExcedidoException.class)
    public ResponseEntity<ProblemDetail> handleReportLimit(ReporteLimiteExcedidoException ex,
                                                           HttpServletRequest req) {
        return problem(HttpStatus.PAYLOAD_TOO_LARGE, "Reporte demasiado grande", "report-limit-exceeded",
                "El reporte supera los límites permitidos. Reduzca el ámbito de consulta.", req);
    }

    @ExceptionHandler(ReporteConcurrenciaExcedidaException.class)
    public ResponseEntity<ProblemDetail> handleReportConcurrency(ReporteConcurrenciaExcedidaException ex,
                                                                 HttpServletRequest req) {
        return problem(HttpStatus.TOO_MANY_REQUESTS, "Generación ocupada", "report-generation-busy",
                "La generación de reportes está temporalmente ocupada. Intente nuevamente.", req);
    }

    // ── 500 Internal Server Error ─────────────────────────────────────────────

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleGeneric(Exception ex, HttpServletRequest req) {
        log.error("Error interno no controlado en {}: {}", req != null ? req.getRequestURI() : "", ex.getMessage(), ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Error interno del servidor", "internal-error",
            "Error interno del servidor. Contacte al administrador del sistema.", req);
    }

    // ── Helpers RFC 7807 ──────────────────────────────────────────────────────

    private ResponseEntity<ProblemDetail> badRequestValidation(String title, String typeSlug,
                                                               String detailMessage, String mensaje,
                                                               List<String> errores, HttpServletRequest req) {
        ProblemDetail detail = createProblem(HttpStatus.BAD_REQUEST, title, typeSlug, detailMessage, req);
        detail.setProperty("mensaje", mensaje);
        detail.setProperty("errores", errores);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(detail);
    }

    private String formatConstraintViolation(ConstraintViolation<?> violation) {
        String path = violation.getPropertyPath() != null ? violation.getPropertyPath().toString() : "";
        int lastDot = path.lastIndexOf('.');
        String leaf = lastDot >= 0 && lastDot + 1 < path.length() ? path.substring(lastDot + 1) : path;
        String safeParam = sanitizeParamName(leaf);
        String msg = violation.getMessage() != null ? violation.getMessage() : "valor inválido";
        return safeParam + ": " + msg;
    }

    private String sanitizeParamName(String raw) {
        if (raw == null || !SAFE_PARAM_NAME.matcher(raw).matches()) {
            return "parametro";
        }
        return raw;
    }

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
