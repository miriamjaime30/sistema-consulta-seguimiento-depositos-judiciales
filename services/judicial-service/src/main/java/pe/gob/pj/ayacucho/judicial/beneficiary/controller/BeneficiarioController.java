package pe.gob.pj.ayacucho.judicial.beneficiary.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.BeneficiarioBusquedaResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.BeneficiarioResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.BuscarBeneficiarioPorDniRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.CorregirVinculacionUsuarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.DesvincularUsuarioBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.RegistrarBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.VincularUsuarioBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.BeneficiarioService;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.BeneficiarioVinculacionService;
import pe.gob.pj.ayacucho.judicial.security.SecurityContextUtil;

import java.util.Objects;
import java.util.UUID;

/**
 * CU-02: Endpoints INTERNOS de gestión de beneficiarios y vinculación segura de cuentas
 * exclusivas del portal ({@code BENEFICIARIO}).
 */
@RestController
@RequestMapping("/api/v1/beneficiarios")
public class BeneficiarioController {

    private final BeneficiarioService beneficiarioService;
    private final BeneficiarioVinculacionService beneficiarioVinculacionService;

    public BeneficiarioController(BeneficiarioService beneficiarioService) {
        this(beneficiarioService, null);
    }

    @Autowired
    public BeneficiarioController(
            BeneficiarioService beneficiarioService,
            BeneficiarioVinculacionService beneficiarioVinculacionService) {
        this.beneficiarioService = beneficiarioService;
        this.beneficiarioVinculacionService = beneficiarioVinculacionService;
    }

    /**
     * POST /api/v1/beneficiarios — Registrar nuevo beneficiario.
     */
    @PostMapping
    @PreAuthorize("hasAuthority('DEPOSITO_REGISTRAR')")
    public ResponseEntity<BeneficiarioResponse> registrar(
            @Valid @RequestBody RegistrarBeneficiarioRequest request,
            Authentication auth,
            HttpServletRequest httpReq) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        BeneficiarioResponse response = beneficiarioService.registrar(request, idUsuario, httpReq.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /**
     * GET /api/v1/beneficiarios/{id} — Consultar beneficiario por ID.
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR')")
    public ResponseEntity<BeneficiarioResponse> buscarPorId(@PathVariable Long id) {
        return ResponseEntity.ok(beneficiarioService.buscarPorId(id));
    }

    /**
     * POST /api/v1/beneficiarios/buscar — Consultar beneficiario por DNI sin exponer PII en la URL.
     */
    @PostMapping("/buscar")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR')")
    public ResponseEntity<BeneficiarioBusquedaResponse> buscarPorDni(
            @Valid @RequestBody BuscarBeneficiarioPorDniRequest request) {
        return ResponseEntity.ok(beneficiarioService.buscarPorDni(request.dni()));
    }

    /**
     * PUT /api/v1/beneficiarios/{id}/vinculacion-usuario — Vinculación inicial de un beneficiario
     * con una cuenta exclusiva del rol {@code BENEFICIARIO}.
     */
    @PutMapping("/{id}/vinculacion-usuario")
    @PreAuthorize("hasAuthority('BENEFICIARIO_VINCULAR_USUARIO')")
    public ResponseEntity<BeneficiarioResponse> vincularUsuario(
            @PathVariable Long id,
            @Valid @RequestBody VincularUsuarioBeneficiarioRequest request,
            Authentication auth,
            HttpServletRequest httpReq) {
        UUID idActor = SecurityContextUtil.getAuthenticatedUserId(auth);
        String bearerToken = extractBearerToken(httpReq);
        String correlationId = httpReq.getHeader("X-Correlation-Id");
        return ResponseEntity.ok(requireVinculacionService().vincularUsuario(
                id, request, idActor, bearerToken, correlationId, httpReq.getRemoteAddr()));
    }

    /**
     * POST /api/v1/beneficiarios/{id}/vinculacion-usuario/corregir — Corrección justificada y
     * auditada de la cuenta vinculada a un beneficiario.
     */
    @PostMapping("/{id}/vinculacion-usuario/corregir")
    @PreAuthorize("hasAuthority('BENEFICIARIO_VINCULAR_USUARIO')")
    public ResponseEntity<BeneficiarioResponse> corregirVinculacion(
            @PathVariable Long id,
            @Valid @RequestBody CorregirVinculacionUsuarioRequest request,
            Authentication auth,
            HttpServletRequest httpReq) {
        UUID idActor = SecurityContextUtil.getAuthenticatedUserId(auth);
        String bearerToken = extractBearerToken(httpReq);
        String correlationId = httpReq.getHeader("X-Correlation-Id");
        return ResponseEntity.ok(requireVinculacionService().corregirVinculacion(
                id, request, idActor, bearerToken, correlationId, httpReq.getRemoteAddr()));
    }

    /**
     * POST /api/v1/beneficiarios/{id}/vinculacion-usuario/desvincular — Desvinculación explícita
     * y auditada de la cuenta vinculada a un beneficiario.
     */
    @PostMapping("/{id}/vinculacion-usuario/desvincular")
    @PreAuthorize("hasAuthority('BENEFICIARIO_VINCULAR_USUARIO')")
    public ResponseEntity<BeneficiarioResponse> desvincularUsuario(
            @PathVariable Long id,
            @Valid @RequestBody DesvincularUsuarioBeneficiarioRequest request,
            Authentication auth,
            HttpServletRequest httpReq) {
        UUID idActor = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.ok(requireVinculacionService().desvincularUsuario(
                id, request, idActor, httpReq.getRemoteAddr()));
    }

    private BeneficiarioVinculacionService requireVinculacionService() {
        return Objects.requireNonNull(
                beneficiarioVinculacionService,
                "BeneficiarioVinculacionService no configurado");
    }

    private String extractBearerToken(HttpServletRequest httpReq) {
        String header = httpReq.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || header.length() <= 7 || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        String token = header.substring(7).trim();
        return token.isEmpty() ? null : token;
    }
}
