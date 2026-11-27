package pe.gob.pj.ayacucho.judicial.beneficiary.controller;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiDepositoDetalleResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiDepositoResumenResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiHistorialDepositoResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.PortalBeneficiarioConsultaService;
import pe.gob.pj.ayacucho.judicial.change_request.dto.PageResponse;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.security.SecurityContextUtil;

import java.util.List;
import java.util.UUID;

/**
 * Endpoints autónomos de consulta para el beneficiario autenticado ({@code ROLE_BENEFICIARIO}).
 * Resuelve la titularidad exclusivamente desde el claim {@code sub} del JWT validado y nunca
 * acepta identificadores de beneficiario enviados por el cliente.
 */
@RestController
@Validated
@RequestMapping("/api/v1")
public class MisConsultasBeneficiarioController {

    private final PortalBeneficiarioConsultaService consultaService;

    public MisConsultasBeneficiarioController(PortalBeneficiarioConsultaService consultaService) {
        this.consultaService = consultaService;
    }

    @GetMapping("/mis-expedientes")
    @PreAuthorize("hasRole('BENEFICIARIO') and hasAuthority('BENEFICIARIO_EXPEDIENTE_CONSULTAR')")
    public ResponseEntity<PageResponse<MiExpedienteResponse>> listarMisExpedientes(
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "El parámetro 'page' debe ser >= 0") int page,
            @RequestParam(defaultValue = "20")
            @Min(value = 1, message = "El parámetro 'size' debe ser >= 1")
            @Max(value = 50, message = "El parámetro 'size' no puede exceder 50") int size,
            @RequestParam(required = false) String sort,
            Authentication auth) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.ok(consultaService.listarMisExpedientes(idUsuario, page, size, sort));
    }

    @GetMapping("/mis-expedientes/{id}")
    @PreAuthorize("hasRole('BENEFICIARIO') and hasAuthority('BENEFICIARIO_EXPEDIENTE_CONSULTAR')")
    public ResponseEntity<MiExpedienteResponse> obtenerMiExpediente(
            @PathVariable Long id,
            Authentication auth) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.ok(consultaService.obtenerMiExpediente(idUsuario, id));
    }

    @GetMapping("/mis-depositos")
    @PreAuthorize("hasRole('BENEFICIARIO') and hasAuthority('BENEFICIARIO_DEPOSITO_CONSULTAR')")
    public ResponseEntity<PageResponse<MiDepositoResumenResponse>> listarMisDepositos(
            @RequestParam(required = false) Long idExpediente,
            @RequestParam(required = false) EstadoDeposito estado,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "El parámetro 'page' debe ser >= 0") int page,
            @RequestParam(defaultValue = "20")
            @Min(value = 1, message = "El parámetro 'size' debe ser >= 1")
            @Max(value = 50, message = "El parámetro 'size' no puede exceder 50") int size,
            @RequestParam(required = false) String sort,
            Authentication auth) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.ok(consultaService.listarMisDepositos(
                idUsuario, idExpediente, estado, page, size, sort));
    }

    @GetMapping("/mis-depositos/{id}")
    @PreAuthorize("hasRole('BENEFICIARIO') and hasAuthority('BENEFICIARIO_DEPOSITO_CONSULTAR')")
    public ResponseEntity<MiDepositoDetalleResponse> obtenerMiDeposito(
            @PathVariable Long id,
            Authentication auth) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.ok(consultaService.obtenerMiDeposito(idUsuario, id));
    }

    @GetMapping("/mis-depositos/{id}/historial")
    @PreAuthorize("hasRole('BENEFICIARIO') and hasAuthority('BENEFICIARIO_DEPOSITO_CONSULTAR')")
    public ResponseEntity<List<MiHistorialDepositoResponse>> listarMiHistorialDeposito(
            @PathVariable Long id,
            Authentication auth) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        return ResponseEntity.ok(consultaService.listarMiHistorialDeposito(idUsuario, id));
    }
}
