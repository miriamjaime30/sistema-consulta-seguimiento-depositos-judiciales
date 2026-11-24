package pe.gob.pj.ayacucho.judicial.deposit.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import pe.gob.pj.ayacucho.judicial.deposit.dto.*;
import pe.gob.pj.ayacucho.judicial.deposit.service.DepositoService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import pe.gob.pj.ayacucho.judicial.security.SecurityContextUtil;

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
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'ADMINISTRADOR')")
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
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'ADMINISTRADOR', 'PERSONAL_VALIDADOR')")
    public ResponseEntity<DepositoResponse> buscarPorId(@PathVariable Long id) {
        return ResponseEntity.ok(depositoService.buscarPorId(id));
    }

    /**
     * GET /api/v1/depositos/{id}/version-vigente — Versión actualmente vigente (CU-05).
     */
    @GetMapping("/{id}/version-vigente")
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'ADMINISTRADOR', 'PERSONAL_VALIDADOR')")
    public ResponseEntity<DepositoVersionResponse> versionVigente(@PathVariable Long id) {
        return ResponseEntity.ok(depositoService.consultarVersionVigente(id));
    }

    /**
     * GET /api/v1/depositos/{id}/versiones — Todas las versiones históricas (CU-05).
     */
    @GetMapping("/{id}/versiones")
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'ADMINISTRADOR', 'PERSONAL_VALIDADOR')")
    public ResponseEntity<List<DepositoVersionResponse>> todasVersiones(@PathVariable Long id) {
        return ResponseEntity.ok(depositoService.consultarTodasVersiones(id));
    }

    /**
     * POST /api/v1/depositos/{id}/versiones — Crear nueva versión (CU-05).
     */
    @PostMapping("/{id}/versiones")
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'ADMINISTRADOR')")
    public ResponseEntity<DepositoVersionResponse> nuevaVersion(
            @PathVariable Long id,
            @Valid @RequestBody NuevaVersionDepositoRequest request,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(depositoService.crearNuevaVersion(id, request, idUsuario, httpReq.getRemoteAddr()));
    }
}
