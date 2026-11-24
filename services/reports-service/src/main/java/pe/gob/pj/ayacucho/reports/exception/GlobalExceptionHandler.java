package pe.gob.pj.ayacucho.reports.exception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.net.URI;
import java.time.Instant;

/**
 * Manejador centralizado de excepciones con respuestas en formato RFC 7807 Problem Details.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(HistorialNoDisponibleException.class)
    public ProblemDetail handleHistorialNoDisponible(HistorialNoDisponibleException ex, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setTitle("Historial no disponible");
        problem.setType(URI.create("https://pj.ayacucho.gob.pe/errors/historial-no-disponible"));
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("expedienteId", ex.getExpedienteId());
        problem.setProperty("timestamp", Instant.now().toString());
        return problem;
    }

    @ExceptionHandler(EventoNoEncontradoException.class)
    public ProblemDetail handleEventoNoEncontrado(EventoNoEncontradoException ex, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setTitle("Evento no encontrado");
        problem.setType(URI.create("https://pj.ayacucho.gob.pe/errors/evento-no-encontrado"));
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("eventId", ex.getEventId());
        problem.setProperty("timestamp", Instant.now().toString());
        return problem;
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ProblemDetail handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.FORBIDDEN,
                "No posee los privilegios ni el rol requerido para consultar este recurso."
        );
        problem.setTitle("Acceso denegado");
        problem.setType(URI.create("https://pj.ayacucho.gob.pe/errors/forbidden"));
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("timestamp", Instant.now().toString());
        return problem;
    }

    @ExceptionHandler(AuthenticationException.class)
    public ProblemDetail handleAuthenticationException(AuthenticationException ex, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.UNAUTHORIZED,
                "Se requiere autenticación válida con token JWT para acceder a este recurso."
        );
        problem.setTitle("No autenticado");
        problem.setType(URI.create("https://pj.ayacucho.gob.pe/errors/unauthorized"));
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("timestamp", Instant.now().toString());
        return problem;
    }

    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            HandlerMethodValidationException.class,
            ConstraintViolationException.class,
            MethodArgumentTypeMismatchException.class,
            IllegalArgumentException.class
    })
    public ProblemDetail handleBadRequest(Exception ex, HttpServletRequest request) {
        String detail = ex.getMessage() != null ? ex.getMessage() : "Parámetro de consulta no válido";
        if (ex instanceof MethodArgumentTypeMismatchException mismatch) {
            detail = "El parámetro '" + mismatch.getName() + "' tiene un formato o tipo de dato no válido";
        }

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setTitle("Parámetro inválido");
        problem.setType(URI.create("https://pj.ayacucho.gob.pe/errors/bad-request"));
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("timestamp", Instant.now().toString());
        return problem;
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleGenericException(Exception ex, HttpServletRequest request) {
        log.error("Excepción interna no controlada al atender {}: {}", request.getRequestURI(), ex.getMessage(), ex);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Ha ocurrido un error interno al procesar la consulta. Por favor comuníquese con el administrador."
        );
        problem.setTitle("Error interno del servidor");
        problem.setType(URI.create("https://pj.ayacucho.gob.pe/errors/internal-error"));
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("timestamp", Instant.now().toString());
        return problem;
    }
}
