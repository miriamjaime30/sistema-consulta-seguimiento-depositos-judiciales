package pe.gob.pj.ayacucho.judicial.beneficiary.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.*;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.AsociacionResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.CrearAsociacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.SolicitarRevocacionAsociacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.SubsanarRevocacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.AsociacionService;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
import pe.gob.pj.ayacucho.judicial.security.SecurityContextUtil;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * CU-03: Vinculación temporal de beneficiarios con expedientes y solicitudes cuatro ojos de revocación.
 */
@RestController
@RequestMapping("/api/v1/asociaciones")
public class AsociacionController {

    private final AsociacionService asociacionService;
    private final SolicitudCambioService solicitudCambioService;

    public AsociacionController(AsociacionService asociacionService) {
        this(asociacionService, null);
    }

    @Autowired
    public AsociacionController(AsociacionService asociacionService,
                                SolicitudCambioService solicitudCambioService) {
        this.asociacionService = asociacionService;
        this.solicitudCambioService = solicitudCambioService;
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

    /**
     * Desvinculación ordinaria (ACTIVO -> INACTIVO) por conclusión del proceso judicial.
     */
    @PostMapping("/{idRelacion}/desvincular")
    @PreAuthorize("hasAuthority('DEPOSITO_REGISTRAR')")
    public ResponseEntity<AsociacionResponse> desvincular(
            @PathVariable Long idRelacion,
            @RequestBody(required = false) Map<String, String> body,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        String motivo = body != null ? body.get("motivo") : null;
        return ResponseEntity.ok(asociacionService.desvincular(idRelacion, motivo, idUsuario, httpReq.getRemoteAddr()));
    }

    /**
     * Crea una solicitud cuatro ojos para revocar una asociación beneficiario-expediente (REVOCACION_ASOCIACION).
     * Requiere ASOCIACION_REVOCAR_SOLICITAR y queda en estado PENDIENTE hasta aprobación de un validador distinto.
     */
    @PostMapping("/{idRelacion}/solicitudes-revocacion")
    @PreAuthorize("hasAuthority('ASOCIACION_REVOCAR_SOLICITAR')")
    public ResponseEntity<SolicitudCambioResponse> solicitarRevocacion(
            @PathVariable Long idRelacion,
            @Valid @RequestBody SolicitarRevocacionAsociacionRequest request,
            Authentication auth, HttpServletRequest httpReq) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        if (solicitudCambioService == null) {
            throw new IllegalStateException("SolicitudCambioService no disponible");
        }
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(solicitudCambioService.solicitarRevocacionAsociacion(
                idRelacion, request, idUsuario, httpReq.getRemoteAddr()));
    }

    /**
     * Subsanación explícita y reenvío a PENDIENTE de una solicitud OBSERVADA de revocación.
     * Solo puede ejecutarla el solicitante original con authority ASOCIACION_REVOCAR_SOLICITAR.
     */
    @PostMapping("/{idRelacion}/solicitudes-revocacion/{idSolicitud}/subsanar")
    @PreAuthorize("hasAuthority('ASOCIACION_REVOCAR_SOLICITAR')")
    public ResponseEntity<SolicitudCambioResponse> subsanarRevocacion(
            @PathVariable Long idRelacion,
            @PathVariable Long idSolicitud,
            @Valid @RequestBody SubsanarRevocacionRequest request,
            Authentication auth,
            HttpServletRequest httpReq) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        if (solicitudCambioService == null) {
            throw new IllegalStateException("SolicitudCambioService no disponible");
        }
        Set<String> authorities = auth != null && auth.getAuthorities() != null
            ? auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet())
            : Set.of();
        return ResponseEntity.ok(solicitudCambioService.subsanarRevocacionAsociacion(
            idRelacion, idSolicitud, request, idUsuario, httpReq.getRemoteAddr(), authorities));
    }

    /**
     * Endpoint legado de revocación directa deshabilitado definitivamente (TASK-RBAC-04 §7).
     * Retira cualquier facultad de ADMINISTRADOR y bloquea toda revocación unilateral sin cuatro ojos.
     */
    @PostMapping("/{idRelacion}/revocar")
    @PreAuthorize("hasAuthority('ASOCIACION_REVOCAR_SOLICITAR')")
    public ResponseEntity<ProblemDetail> revocarDeshabilitado(
            @PathVariable Long idRelacion,
            HttpServletRequest httpReq) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
            HttpStatus.GONE,
            "La revocación directa ha sido deshabilitada. Solicite la revocación mediante el flujo cuatro ojos en /api/v1/asociaciones/"
                + idRelacion + "/solicitudes-revocacion.");
        problem.setTitle("Endpoint retirado");
        problem.setType(URI.create("https://pj.ayacucho.gob.pe/errors/endpoint-deprecated"));
        if (httpReq != null && httpReq.getRequestURI() != null) {
            problem.setInstance(URI.create(httpReq.getRequestURI()));
        }
        problem.setProperty("timestamp", Instant.now().toString());
        problem.setProperty("mensaje", problem.getDetail());
        return ResponseEntity.status(HttpStatus.GONE)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }

    @GetMapping("/{idRelacion}")
    @PreAuthorize("hasAuthority('ASOCIACION_CONSULTAR')")
    public ResponseEntity<AsociacionResponse> buscarPorId(@PathVariable Long idRelacion) {
        return ResponseEntity.ok(asociacionService.buscarPorId(idRelacion));
    }

    @GetMapping("/expediente/{idExpediente}")
    @PreAuthorize("hasAuthority('ASOCIACION_CONSULTAR')")
    public ResponseEntity<List<AsociacionResponse>> listarPorExpediente(@PathVariable Long idExpediente) {
        return ResponseEntity.ok(asociacionService.listarPorExpediente(idExpediente));
    }

    @GetMapping("/historial")
    @PreAuthorize("hasAuthority('ASOCIACION_CONSULTAR')")
    public ResponseEntity<List<AsociacionResponse>> historial(
            @RequestParam Long idBeneficiario,
            @RequestParam Long idExpediente) {
        return ResponseEntity.ok(asociacionService.historial(idBeneficiario, idExpediente));
    }
}
