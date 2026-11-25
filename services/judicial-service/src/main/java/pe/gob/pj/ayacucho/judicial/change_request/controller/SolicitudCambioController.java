package pe.gob.pj.ayacucho.judicial.change_request.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.PageResponse;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudActuacionResponse;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import pe.gob.pj.ayacucho.judicial.security.SecurityContextUtil;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * CU-06 y CU-07: Gestión de solicitudes de cambio con principio cuatro ojos.
 */
@RestController
@RequestMapping("/api/v1/solicitudes-cambio")
@Validated
public class SolicitudCambioController {

    private final SolicitudCambioService solicitudService;

    public SolicitudCambioController(SolicitudCambioService solicitudService) {
        this.solicitudService = solicitudService;
    }

    /**
     * POST — Registrar nueva solicitud. El registrador viene del JWT y el tipo exige authority dedicada.
     */
    @PostMapping
    @PreAuthorize("hasAnyAuthority('DEPOSITO_REGISTRAR', 'ASOCIACION_REVOCAR_SOLICITAR')")
    public ResponseEntity<SolicitudCambioResponse> registrar(
            @Valid @RequestBody RegistrarSolicitudCambioRequest request,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(solicitudService.registrar(request, idUsuario, httpReq.getRemoteAddr(), extractAuthorities(auth)));
    }

    /**
     * GET — Listar solicitudes pendientes paginadas y filtradas según los permisos de validación del usuario.
     *
     * <p>Parámetros de paginación:
     * <ul>
     *   <li>{@code page} — índice 0-based de página (default: 0, mínimo: 0).</li>
     *   <li>{@code size} — tamaño de página (default: 20, rango: 1-100).</li>
     *   <li>{@code tipoCambio} — filtro opcional por tipo; si no se tiene permiso sobre él se rechaza con 403.</li>
     * </ul>
     */
    @GetMapping("/pendientes")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_VALIDAR', 'ASOCIACION_REVOCAR_VALIDAR')")
    public ResponseEntity<PageResponse<SolicitudCambioResponse>> listarPendientes(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) TipoCambio tipoCambio,
            Authentication auth) {
        return ResponseEntity.ok(solicitudService.listarPendientes(
            extractAuthorities(auth), page, size, tipoCambio));
    }

    /**
     * GET — Consultar por id validando permiso del dominio correspondiente.
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR', 'ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_SOLICITAR', 'ASOCIACION_REVOCAR_VALIDAR')")
    public ResponseEntity<SolicitudCambioResponse> buscarPorId(@PathVariable Long id, Authentication auth) {
        return ResponseEntity.ok(solicitudService.buscarPorId(id, extractAuthorities(auth)));
    }

    /**
     * GET — Historial cronológico de actuaciones (auditoria_judicial) de una solicitud.
     */
    @GetMapping("/{id}/actuaciones")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR', 'ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_SOLICITAR', 'ASOCIACION_REVOCAR_VALIDAR')")
    public ResponseEntity<List<SolicitudActuacionResponse>> historialActuaciones(
            @PathVariable Long id,
            Authentication auth) {
        return ResponseEntity.ok(solicitudService.historialActuaciones(id, extractAuthorities(auth)));
    }

    /**
     * GET — Historial por depósito.
     */
    @GetMapping("/deposito/{idDeposito}")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR')")
    public ResponseEntity<List<SolicitudCambioResponse>> historialPorDeposito(@PathVariable Long idDeposito) {
        return ResponseEntity.ok(solicitudService.historialPorDeposito(idDeposito));
    }

    /**
     * GET — Historial de solicitudes de revocación por asociación.
     */
    @GetMapping("/asociacion/{idRelacion}")
    @PreAuthorize("hasAnyAuthority('ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_SOLICITAR', 'ASOCIACION_REVOCAR_VALIDAR')")
    public ResponseEntity<List<SolicitudCambioResponse>> historialPorAsociacion(@PathVariable Long idRelacion) {
        return ResponseEntity.ok(solicitudService.historialPorAsociacion(idRelacion));
    }

    /**
     * POST /{id}/aprobar — CU-07: Aprobar (cuatro ojos, validador != registrador y authority por tipo).
     */
    @PostMapping("/{id}/aprobar")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_VALIDAR', 'ASOCIACION_REVOCAR_VALIDAR')")
    public ResponseEntity<SolicitudCambioResponse> aprobar(
            @PathVariable Long id,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idValidador = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.ok(
            solicitudService.aprobar(id, idValidador, httpReq.getRemoteAddr(), extractAuthorities(auth)));
    }

    /**
     * POST /{id}/observar — Observar con motivo.
     */
    @PostMapping("/{id}/observar")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_VALIDAR', 'ASOCIACION_REVOCAR_VALIDAR')")
    public ResponseEntity<SolicitudCambioResponse> observar(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, String> body,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idValidador = SecurityContextUtil.getAuthenticatedUserId(auth);
        String motivo = body != null ? body.getOrDefault("motivo", "") : "";
        return ResponseEntity.ok(solicitudService.observar(
            id, motivo, idValidador, httpReq.getRemoteAddr(), extractAuthorities(auth)));
    }

    /**
     * POST /{id}/rechazar — Rechazar con motivo.
     */
    @PostMapping("/{id}/rechazar")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_VALIDAR', 'ASOCIACION_REVOCAR_VALIDAR')")
    public ResponseEntity<SolicitudCambioResponse> rechazar(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, String> body,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idValidador = SecurityContextUtil.getAuthenticatedUserId(auth);
        String motivo = body != null ? body.getOrDefault("motivo", "") : "";
        return ResponseEntity.ok(solicitudService.rechazar(
            id, motivo, idValidador, httpReq.getRemoteAddr(), extractAuthorities(auth)));
    }

    private Set<String> extractAuthorities(Authentication auth) {
        if (auth == null || auth.getAuthorities() == null) {
            return Set.of();
        }
        return auth.getAuthorities().stream()
            .map(GrantedAuthority::getAuthority)
            .collect(Collectors.toSet());
    }
}
