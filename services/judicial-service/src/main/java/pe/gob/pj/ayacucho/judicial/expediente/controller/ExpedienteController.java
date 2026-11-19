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

import java.util.UUID;

/**
 * CU-01: Endpoints de gestión de expedientes judiciales.
 * Solo accesible con autenticación JWT válida y roles institucionales.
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
     * Autorizado para: PERSONAL_JUDICIAL, ADMINISTRADOR
     */
    @PostMapping
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'ADMINISTRADOR')")
    public ResponseEntity<ExpedienteResponse> registrar(
            @Valid @RequestBody RegistrarExpedienteRequest request,
            Authentication auth,
            HttpServletRequest httpReq) {
        UUID idUsuario = extraerIdUsuario(auth);
        String ip = httpReq.getRemoteAddr();
        ExpedienteResponse response = expedienteService.registrar(request, idUsuario, ip);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /**
     * PUT /api/v1/expedientes/{id} — Actualizar expediente judicial existente.
     * Autorizado para: PERSONAL_JUDICIAL, ADMINISTRADOR
     */
    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'ADMINISTRADOR')")
    public ResponseEntity<ExpedienteResponse> actualizar(
            @PathVariable Long id,
            @Valid @RequestBody ActualizarExpedienteRequest request,
            Authentication auth,
            HttpServletRequest httpReq) {
        UUID idUsuario = extraerIdUsuario(auth);
        String ip = httpReq.getRemoteAddr();
        ExpedienteResponse response = expedienteService.actualizar(id, request, idUsuario, ip);
        return ResponseEntity.ok(response);
    }

    /**
     * GET /api/v1/expedientes/{id} — Consultar expediente por ID.
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'ADMINISTRADOR', 'PERSONAL_VALIDADOR')")
    public ResponseEntity<ExpedienteResponse> buscarPorId(@PathVariable Long id) {
        return ResponseEntity.ok(expedienteService.buscarPorId(id));
    }

    /**
     * GET /api/v1/expedientes/numero/{numero} — Consultar expediente por número oficial.
     */
    @GetMapping("/numero/{numero}")
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'ADMINISTRADOR', 'PERSONAL_VALIDADOR')")
    public ResponseEntity<ExpedienteResponse> buscarPorNumero(@PathVariable String numero) {
        return ResponseEntity.ok(expedienteService.buscarPorNumero(numero));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private UUID extraerIdUsuario(Authentication auth) {
        if (auth == null || auth.getName() == null) {
            return UUID.fromString("00000000-0000-0000-0000-000000000000");
        }
        try {
            return UUID.fromString(auth.getName());
        } catch (IllegalArgumentException e) {
            return UUID.fromString("00000000-0000-0000-0000-000000000000");
        }
    }
}
