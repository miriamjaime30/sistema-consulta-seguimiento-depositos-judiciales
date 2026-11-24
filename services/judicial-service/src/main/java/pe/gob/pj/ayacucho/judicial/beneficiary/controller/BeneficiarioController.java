package pe.gob.pj.ayacucho.judicial.beneficiary.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.BeneficiarioResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.RegistrarBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.BeneficiarioService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import pe.gob.pj.ayacucho.judicial.security.SecurityContextUtil;

import java.util.UUID;

/**
 * CU-02: Endpoints INTERNOS de gestión de beneficiarios.
 * No existe ningún endpoint público. Sin rol BENEFICIARIO.
 * Solo personal judicial autorizado puede operar beneficiarios.
 */
@RestController
@RequestMapping("/api/v1/beneficiarios")
public class BeneficiarioController {

    private final BeneficiarioService beneficiarioService;

    public BeneficiarioController(BeneficiarioService beneficiarioService) {
        this.beneficiarioService = beneficiarioService;
    }

    /**
     * POST /api/v1/beneficiarios — Registrar nuevo beneficiario.
     */
    @PostMapping
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'ADMINISTRADOR')")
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
    @PreAuthorize("hasAnyRole('PERSONAL_JUDICIAL', 'ADMINISTRADOR', 'PERSONAL_VALIDADOR')")
    public ResponseEntity<BeneficiarioResponse> buscarPorId(@PathVariable Long id) {
        return ResponseEntity.ok(beneficiarioService.buscarPorId(id));
    }
}
