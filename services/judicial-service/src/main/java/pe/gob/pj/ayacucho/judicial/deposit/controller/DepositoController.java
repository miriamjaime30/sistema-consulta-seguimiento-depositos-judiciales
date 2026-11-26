package pe.gob.pj.ayacucho.judicial.deposit.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import pe.gob.pj.ayacucho.judicial.deposit.dto.*;
import pe.gob.pj.ayacucho.judicial.deposit.service.DepositoService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import pe.gob.pj.ayacucho.judicial.security.SecurityContextUtil;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * CU-04 y CU-05: Gestión y versionamiento de depósitos judiciales.
 */
@RestController
@RequestMapping("/api/v1/depositos")
public class DepositoController {

    private final DepositoService depositoService;

    public DepositoController(DepositoService depositoService) {
        this.depositoService = depositoService;
    }

    /**
     * POST /api/v1/depositos — Registrar nuevo depósito (CU-04).
     */
    @PostMapping
    @PreAuthorize("hasAuthority('DEPOSITO_REGISTRAR')")
    public ResponseEntity<DepositoResponse> registrar(
            @Valid @RequestBody RegistrarDepositoRequest request,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(depositoService.registrar(request, idUsuario, httpReq.getRemoteAddr()));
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
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
            HttpStatus.GONE,
            "El versionamiento directo de depósitos ha sido deshabilitado definitivamente. "
                + "Solicite la modificación administrativa mediante el flujo cuatro ojos en "
                + "/api/v1/solicitudes-cambio (tipoCambio=MODIFICACION_DEPOSITO, depósito id=" + id + ").");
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
