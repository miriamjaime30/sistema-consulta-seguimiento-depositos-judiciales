package pe.gob.pj.ayacucho.judicial.shared.exception;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.method.MethodValidationResult;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;

import java.sql.SQLException;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("GlobalExceptionHandler — Pruebas Unitarias RFC 7807 (TASK-GLOBAL-02-FIX-02)")
class GlobalExceptionHandlerTest {

    private GlobalExceptionHandler handler;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        handler = new GlobalExceptionHandler();
        request = new MockHttpServletRequest("GET", "/api/v1/solicitudes-cambio/pendientes");
    }

    @Test
    @DisplayName("MethodArgumentTypeMismatchException produce HTTP 400 RFC 7807 sin filtrar tipos Java")
    void handleTypeMismatch_retorna400SinDetallesInternos() throws Exception {
        MethodParameter param = new MethodParameter(
            SampleEndpoint.class.getDeclaredMethod("pendientes", TipoCambio.class), 0);
        MethodArgumentTypeMismatchException ex = new MethodArgumentTypeMismatchException(
            "INVALIDO", TipoCambio.class, "tipoCambio", param, new IllegalArgumentException("No enum constant pe.gob.pj.TipoCambio.INVALIDO"));

        ResponseEntity<ProblemDetail> resp = handler.handleTypeMismatch(ex, request);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(resp.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        ProblemDetail body = resp.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(400);
        assertThat(body.getTitle()).isNotBlank();
        assertThat(body.getDetail()).contains("tipoCambio").doesNotContain("TipoCambio").doesNotContain("pe.gob");
        assertThat(body.getProperties()).containsKey("errores");
    }

    @Test
    @DisplayName("ConstraintViolationException produce HTTP 400 RFC 7807 omitiendo nombre de método Java")
    @SuppressWarnings("unchecked")
    void handleConstraintViolation_retorna400SinNombreMetodo() {
        ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
        Path path = mock(Path.class);
        when(path.toString()).thenReturn("listarPendientes.size");
        when(violation.getPropertyPath()).thenReturn(path);
        when(violation.getMessage()).thenReturn("must be less than or equal to 100");

        ConstraintViolationException ex = new ConstraintViolationException(Set.of(violation));

        ResponseEntity<ProblemDetail> resp = handler.handleConstraintViolation(ex, request);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(resp.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        ProblemDetail body = resp.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(400);
        assertThat(body.getTitle()).isNotBlank();
        assertThat(body.getDetail()).isNotBlank();
        assertThat(body.getProperties()).containsKey("errores");
        List<String> errores = (List<String>) body.getProperties().get("errores");
        assertThat(errores).containsExactly("size: must be less than or equal to 100");
        assertThat(errores.get(0)).doesNotContain("listarPendientes");
    }

    @Test
    @DisplayName("HandlerMethodValidationException produce HTTP 400 RFC 7807")
    @SuppressWarnings("unchecked")
    void handleHandlerMethodValidation_retorna400() throws Exception {
        MethodParameter param = new MethodParameter(
            SampleEndpoint.class.getDeclaredMethod("paginar", int.class), 0);
        ParameterValidationResult pvr = mock(ParameterValidationResult.class);
        when(pvr.getMethodParameter()).thenReturn(param);
        when(pvr.getResolvableErrors()).thenReturn(List.of(new DefaultMessageSourceResolvable("must be greater than or equal to 0")));

        MethodValidationResult validationResult = mock(MethodValidationResult.class);
        when(validationResult.getAllValidationResults()).thenReturn(List.of(pvr));

        HandlerMethodValidationException ex = new HandlerMethodValidationException(validationResult);

        ResponseEntity<ProblemDetail> resp = handler.handleHandlerMethodValidation(ex, request);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(resp.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        ProblemDetail body = resp.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(400);
        assertThat(body.getTitle()).isNotBlank();
        assertThat(body.getDetail()).isNotBlank();
        List<String> errores = (List<String>) body.getProperties().get("errores");
        assertThat(errores).hasSize(1);
    }

    @Test
    @DisplayName("AccessDeniedException conserva HTTP 403 y no se convierte en HTTP 400")
    void handleAccessDenied_conserva403() {
        ResponseEntity<ProblemDetail> resp = handler.handleAccessDenied(
            new AccessDeniedException("No autorizado"), request);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("DataIntegrityViolationException por numero_deposito produce HTTP 409 RFC 7807 sin filtrar SQL ni constraints internos")
    void handleConflict_numeroDepositoDuplicado_retorna409SinFugaSql() {
        DataIntegrityViolationException ex = new DataIntegrityViolationException(
            "could not execute statement [ERROR: duplicate key value violates unique constraint \"deposito_judicial_numero_deposito_key\"]",
            new RuntimeException("ERROR: duplicate key value violates unique constraint \"deposito_judicial_numero_deposito_key\" Detail: Key (numero_deposito)=(DEP-2026-0001) already exists.")
        );

        ResponseEntity<ProblemDetail> resp = handler.handleConflict(ex, request);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(resp.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        ProblemDetail body = resp.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(409);
        assertThat(body.getDetail())
            .isEqualTo("Ya existe un depósito registrado con el número indicado.")
            .doesNotContain("deposito_judicial_numero_deposito_key")
            .doesNotContain("ERROR:")
            .doesNotContain("DEP-2026-0001")
            .doesNotContain("SELECT");
    }

    @Test
    @DisplayName("H2: Hibernate ConstraintViolationException con SQLSTATE 23505 y constraint exacta produce mensaje de duplicado sin fuga SQL")
    void handleConflict_hibernate23505YConstraintExacta_retornaMensajeDuplicado() {
        SQLException pg23505 = new SQLException(
            "ERROR: duplicate key value violates unique constraint \"deposito_judicial_numero_deposito_key\"",
            "23505");
        DataIntegrityViolationException ex = new DataIntegrityViolationException(
            "could not execute statement",
            new org.hibernate.exception.ConstraintViolationException(
                "could not execute statement", pg23505, "public.deposito_judicial_numero_deposito_key"));

        ResponseEntity<ProblemDetail> resp = handler.handleConflict(ex, request);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().getDetail())
            .isEqualTo("Ya existe un depósito registrado con el número indicado.")
            .doesNotContain("23505")
            .doesNotContain("deposito_judicial_numero_deposito_key");
    }

    @Test
    @DisplayName("H2: Errores NOT NULL (23502), CHECK (23514), texto ambiguo sobre numero_deposito o UNIQUE ajena NO se clasifican como depósito duplicado")
    void handleConflict_notNullCheckOAmbiguoSobreNumeroDeposito_noRetornaMensajeDuplicado() {
        List<DataIntegrityViolationException> negativos = List.of(
            // NOT NULL con SQLSTATE 23502
            new DataIntegrityViolationException(
                "not-null",
                new SQLException("ERROR: null value in column \"numero_deposito\" of relation \"deposito_judicial\" violates not-null constraint", "23502")),
            // CHECK con SQLSTATE 23514 y nombre parecido
            new DataIntegrityViolationException(
                "check",
                new org.hibernate.exception.ConstraintViolationException(
                    "check",
                    new SQLException("ERROR: new row for relation \"deposito_judicial\" violates check constraint \"chk_numero_deposito\"", "23514"),
                    "chk_numero_deposito")),
            // Texto sin SQLSTATE mencionando not-null en numero_deposito
            new DataIntegrityViolationException(
                "null value in column \"numero_deposito\" violates not-null constraint"),
            // Texto sin SQLSTATE con mera subcadena numero_deposito
            new DataIntegrityViolationException(
                "Error de integridad general en columna numero_deposito sin marcador UNIQUE"),
            // SQLSTATE 23505 en otra tabla/restricción (ej. beneficiario_dni_key)
            new DataIntegrityViolationException(
                "unique other",
                new org.hibernate.exception.ConstraintViolationException(
                    "unique other",
                    new SQLException("ERROR: duplicate key value violates unique constraint \"beneficiario_dni_key\" Key (dni)=(DNI-TEST-001)", "23505"),
                    "beneficiario_dni_key"))
        );

        for (DataIntegrityViolationException negativo : negativos) {
            ResponseEntity<ProblemDetail> resp = handler.handleConflict(negativo, request);
            assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(resp.getBody()).isNotNull();
            assertThat(resp.getBody().getDetail())
                .isEqualTo("La operación infringe una restricción de integridad de datos")
                .isNotEqualTo("Ya existe un depósito registrado con el número indicado.");
        }
    }

    private static final class SampleEndpoint {
        @SuppressWarnings("unused")
        void pendientes(TipoCambio tipoCambio) {}

        @SuppressWarnings("unused")
        void paginar(int page) {}
    }
}
