package pe.gob.pj.ayacucho.judicial.change_request.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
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
 * CU-06 y CU-07: Gestión de solicitudes de cambio con principio cuatro ojos.
 */
@RestController
@RequestMapping("/api/v1/solicitudes-cambio")
public class SolicitudCambioController {

    private final SolicitudCambioService solicitudService;

    public SolicitudCambioController(SolicitudCambioService solicitudService) {
        this.solicitudService = solicitudService;
    }

    /**
     * POST — Registrar nueva solicitud. El registrador viene del JWT.
     */
    @PostMapping
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'ADMINISTRADOR')")
    public ResponseEntity<SolicitudCambioResponse> registrar(
            @Valid @RequestBody RegistrarSolicitudCambioRequest request,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(solicitudService.registrar(request, idUsuario, httpReq.getRemoteAddr()));
    }

    /**
     * GET — Listar solicitudes pendientes.
     */
    @GetMapping("/pendientes")
    @PreAuthorize("hasAnyRole('PERSONAL_VALIDADOR', 'ADMINISTRADOR')")
    public ResponseEntity<List<SolicitudCambioResponse>> listarPendientes() {
        return ResponseEntity.ok(solicitudService.listarPendientes());
    }

    /**
     * GET — Consultar por id.
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'PERSONAL_VALIDADOR', 'ADMINISTRADOR')")
    public ResponseEntity<SolicitudCambioResponse> buscarPorId(@PathVariable Long id) {
        return ResponseEntity.ok(solicitudService.buscarPorId(id));
    }

    /**
     * GET — Historial por depósito.
     */
    @GetMapping("/deposito/{idDeposito}")
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'PERSONAL_VALIDADOR', 'ADMINISTRADOR')")
    public ResponseEntity<List<SolicitudCambioResponse>> historialPorDeposito(@PathVariable Long idDeposito) {
        return ResponseEntity.ok(solicitudService.historialPorDeposito(idDeposito));
    }

    /**
     * POST /{id}/aprobar — CU-07: Aprobar (cuatro ojos, validador != registrador).
     */
    @PostMapping("/{id}/aprobar")
    @PreAuthorize("hasAnyRole('PERSONAL_VALIDADOR', 'ADMINISTRADOR')")
    public ResponseEntity<SolicitudCambioResponse> aprobar(
            @PathVariable Long id,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idValidador = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.ok(solicitudService.aprobar(id, idValidador, httpReq.getRemoteAddr()));
    }

    /**
     * POST /{id}/observar — Observar con motivo.
     */
    @PostMapping("/{id}/observar")
    @PreAuthorize("hasAnyRole('PERSONAL_VALIDADOR', 'ADMINISTRADOR')")
    public ResponseEntity<SolicitudCambioResponse> observar(
            @PathVariable Long id,
            @RequestBody Map<String, String> body,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idValidador = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.ok(solicitudService.observar(id,
            body.getOrDefault("motivo", ""), idValidador, httpReq.getRemoteAddr()));
    }

    /**
     * POST /{id}/rechazar — Rechazar con motivo.
     */
    @PostMapping("/{id}/rechazar")
    @PreAuthorize("hasAnyRole('PERSONAL_VALIDADOR', 'ADMINISTRADOR')")
    public ResponseEntity<SolicitudCambioResponse> rechazar(
            @PathVariable Long id,
            @RequestBody Map<String, String> body,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idValidador = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.ok(solicitudService.rechazar(id,
            body.getOrDefault("motivo", ""), idValidador, httpReq.getRemoteAddr()));
    }
}
