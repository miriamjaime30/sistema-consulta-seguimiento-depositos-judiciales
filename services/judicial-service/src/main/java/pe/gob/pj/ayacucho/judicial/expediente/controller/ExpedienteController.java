package pe.gob.pj.ayacucho.judicial.expediente.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ActualizarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.expediente.dto.RegistrarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.service.ExpedienteService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import pe.gob.pj.ayacucho.judicial.security.SecurityContextUtil;

import java.util.UUID;

/**
 * CU-01: Endpoints de gestión de expedientes judiciales.
 * Solo accesible con autenticación JWT válida y permisos granulares (TASK-RBAC-02).
 */
@RestController
@RequestMapping("/api/v1/expedientes")
public class ExpedienteController {

    private final ExpedienteService expedienteService;

    public ExpedienteController(ExpedienteService expedienteService) {
        this.expedienteService = expedienteService;
    }

    /**
     * POST /api/v1/expedientes — Registrar un nuevo expediente.
     * Autorizado para permiso granular DEPOSITO_REGISTRAR (sin ADMINISTRADOR).
     */
    @PostMapping
    @PreAuthorize("hasAuthority('DEPOSITO_REGISTRAR')")
    public ResponseEntity<ExpedienteResponse> registrar(
            @Valid @RequestBody RegistrarExpedienteRequest request,
            Authentication auth,
            HttpServletRequest httpReq) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        String ip = httpReq.getRemoteAddr();
        ExpedienteResponse response = expedienteService.registrar(request, idUsuario, ip);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /**
     * PUT /api/v1/expedientes/{id} — Actualizar expediente judicial existente.
     * Autorizado para permiso granular DEPOSITO_REGISTRAR (sin ADMINISTRADOR).
     */
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('DEPOSITO_REGISTRAR')")
    public ResponseEntity<ExpedienteResponse> actualizar(
            @PathVariable Long id,
            @Valid @RequestBody ActualizarExpedienteRequest request,
            Authentication auth,
            HttpServletRequest httpReq) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        String ip = httpReq.getRemoteAddr();
        ExpedienteResponse response = expedienteService.actualizar(id, request, idUsuario, ip);
        return ResponseEntity.ok(response);
    }

    /**
     * GET /api/v1/expedientes/{id} — Consultar expediente por ID.
     * Autorizado para permiso granular EXPEDIENTE_CONSULTAR (sin ADMINISTRADOR).
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('EXPEDIENTE_CONSULTAR')")
    public ResponseEntity<ExpedienteResponse> buscarPorId(@PathVariable Long id) {
        return ResponseEntity.ok(expedienteService.buscarPorId(id));
    }

    /**
     * GET /api/v1/expedientes/numero/{numero} — Consultar expediente por número oficial.
     * Autorizado para permiso granular EXPEDIENTE_CONSULTAR (sin ADMINISTRADOR).
     */
    @GetMapping("/numero/{numero}")
    @PreAuthorize("hasAuthority('EXPEDIENTE_CONSULTAR')")
    public ResponseEntity<ExpedienteResponse> buscarPorNumero(@PathVariable String numero) {
        return ResponseEntity.ok(expedienteService.buscarPorNumero(numero));
    }
}
