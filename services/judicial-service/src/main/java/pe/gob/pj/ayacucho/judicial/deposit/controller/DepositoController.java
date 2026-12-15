package pe.gob.pj.ayacucho.judicial.deposit.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import pe.gob.pj.ayacucho.judicial.deposit.dto.*;
import pe.gob.pj.ayacucho.judicial.deposit.service.DepositoService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.time.Instant;
import java.util.List;

/**
 * CU-04 y CU-05: Consulta y versionamiento de depósitos judiciales.
 * <p>
 * TASK-77F (P0-1): el alta directa está retirada. Un depósito oficial solo nace de una solicitud
 * {@code ALTA_DEPOSITO} aprobada con cuatro ojos en {@code /api/v1/solicitudes-cambio}.
 */
@RestController
@RequestMapping("/api/v1/depositos")
@Validated
public class DepositoController {

    private final DepositoService depositoService;

    public DepositoController(DepositoService depositoService) {
        this.depositoService = depositoService;
    }

    /**
     * POST /api/v1/depositos — Alta directa retirada definitivamente (TASK-77F, P0-1).
     * <p>
     * Un depósito oficial solo nace de una solicitud {@code ALTA_DEPOSITO} aprobada por un validador
     * independiente (cuatro ojos). Este endpoint no lee el cuerpo, no invoca servicios ni persiste
     * depósito, versión, historial, auditoría u Outbox.
     */
    @PostMapping
    @PreAuthorize("hasAuthority('DEPOSITO_REGISTRAR')")
    public ResponseEntity<ProblemDetail> registrarDeshabilitado(HttpServletRequest httpReq) {
        return endpointRetirado(
            "El registro directo de depósitos ha sido deshabilitado definitivamente. "
                + "Registre una solicitud de alta en /api/v1/solicitudes-cambio (tipoCambio=ALTA_DEPOSITO); "
                + "el depósito se crea únicamente cuando un validador distinto la aprueba.",
            httpReq);
    }

    /**
     * GET /api/v1/depositos/buscar?numero={numeroDeposito} — Consultar depósito por número oficial.
     */
    @GetMapping("/buscar")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR')")
    public ResponseEntity<DepositoResponse> buscarPorNumero(
            @RequestParam("numero")
            @NotBlank(message = "El número de depósito es obligatorio")
            @Size(max = 50, message = "El número de depósito no puede superar 50 caracteres")
            @Pattern(regexp = "^[A-Za-z0-9._-]+$", message = "El número de depósito contiene caracteres no permitidos")
            String numero) {
        return ResponseEntity.ok(depositoService.buscarPorNumero(numero));
    }

    /**
     * GET /api/v1/depositos/{id} — Consultar depósito.
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR')")
    public ResponseEntity<DepositoResponse> buscarPorId(@PathVariable Long id) {
        return ResponseEntity.ok(depositoService.buscarPorId(id));
    }

    /**
     * GET /api/v1/depositos/{id}/version-vigente — Versión actualmente vigente (CU-05).
     */
    @GetMapping("/{id}/version-vigente")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR')")
    public ResponseEntity<DepositoVersionResponse> versionVigente(@PathVariable Long id) {
        return ResponseEntity.ok(depositoService.consultarVersionVigente(id));
    }

    /**
     * GET /api/v1/depositos/{id}/versiones — Todas las versiones históricas (CU-05).
     */
    @GetMapping("/{id}/versiones")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR')")
    public ResponseEntity<List<DepositoVersionResponse>> todasVersiones(@PathVariable Long id) {
        return ResponseEntity.ok(depositoService.consultarTodasVersiones(id));
    }

    /**
     * POST /api/v1/depositos/{id}/versiones — Endpoint legado retirado definitivamente (TASK-JUD-DEP-05).
     * Impide modificaciones unilaterales sin flujo cuatro ojos o sobre datos financieros inmutables.
     */
    @PostMapping("/{id}/versiones")
    @PreAuthorize("hasAuthority('DEPOSITO_REGISTRAR')")
    public ResponseEntity<ProblemDetail> nuevaVersionDeshabilitada(
            @PathVariable Long id,
            HttpServletRequest httpReq) {
        return endpointRetirado(
            "El versionamiento directo de depósitos ha sido deshabilitado definitivamente. "
                + "Solicite la modificación administrativa mediante el flujo cuatro ojos en "
                + "/api/v1/solicitudes-cambio (tipoCambio=MODIFICACION_DEPOSITO, depósito id=" + id + ").",
            httpReq);
    }

    private static ResponseEntity<ProblemDetail> endpointRetirado(String detalle, HttpServletRequest httpReq) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.GONE, detalle);
        problem.setTitle("Endpoint retirado");
        problem.setType(URI.create("https://pj.ayacucho.gob.pe/errors/endpoint-deprecated"));
        if (httpReq != null && httpReq.getRequestURI() != null && !httpReq.getRequestURI().isBlank()) {
            problem.setInstance(URI.create(httpReq.getRequestURI()));
        }
        problem.setProperty("timestamp", Instant.now().toString());
        problem.setProperty("mensaje", problem.getDetail());
        return ResponseEntity.status(HttpStatus.GONE)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }
}
