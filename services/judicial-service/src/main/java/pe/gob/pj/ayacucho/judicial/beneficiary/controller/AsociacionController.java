package pe.gob.pj.ayacucho.judicial.beneficiary.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.AsociacionResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.CrearAsociacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.AsociacionService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import pe.gob.pj.ayacucho.judicial.security.SecurityContextUtil;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * CU-03: Vinculación temporal de beneficiarios con expedientes.
 */
@RestController
@RequestMapping("/api/v1/asociaciones")
public class AsociacionController {

    private final AsociacionService asociacionService;

    public AsociacionController(AsociacionService asociacionService) {
        this.asociacionService = asociacionService;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('DEPOSITO_REGISTRAR')")
    public ResponseEntity<AsociacionResponse> crear(
            @Valid @RequestBody CrearAsociacionRequest request,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(asociacionService.crear(request, idUsuario, httpReq.getRemoteAddr()));
    }

    @PostMapping("/{idRelacion}/desvincular")
    @PreAuthorize("hasAuthority('DEPOSITO_REGISTRAR')")
    public ResponseEntity<AsociacionResponse> desvincular(
            @PathVariable Long idRelacion,
            @RequestBody Map<String, String> body,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        String motivo = body.getOrDefault("motivo", "Sin motivo especificado");
        return ResponseEntity.ok(asociacionService.desvincular(idRelacion, motivo, idUsuario, httpReq.getRemoteAddr()));
    }

    /**
     * Revocación excepcional de asociación beneficiario-expediente.
     * <p>
     * Decisión TASK-RBAC-02 §2.4: Migración detenida temporalmente por regla de negocio pendiente.
     * La entidad {@code BeneficiarioExpediente} carece de trazabilidad de creador para cuatro ojos,
     * {@code chk_solicitud_tipo} limita las solicitudes de cambio a depósitos y ni
     * {@code PERSONAL_JUDICIAL} ni {@code PERSONAL_VALIDADOR} tienen asignada esta facultad.
     */
    @PostMapping("/{idRelacion}/revocar")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<AsociacionResponse> revocar(
            @PathVariable Long idRelacion,
            @RequestBody Map<String, String> body,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        String motivo = body.getOrDefault("motivo", "Sin motivo especificado");
        return ResponseEntity.ok(asociacionService.revocar(idRelacion, motivo, idUsuario, httpReq.getRemoteAddr()));
    }

    @GetMapping("/historial")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR')")
    public ResponseEntity<List<AsociacionResponse>> historial(
            @RequestParam Long idBeneficiario,
            @RequestParam Long idExpediente) {
        return ResponseEntity.ok(asociacionService.historial(idBeneficiario, idExpediente));
    }
}
