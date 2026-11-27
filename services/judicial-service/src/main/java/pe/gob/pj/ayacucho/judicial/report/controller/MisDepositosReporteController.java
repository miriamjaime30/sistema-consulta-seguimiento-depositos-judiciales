package pe.gob.pj.ayacucho.judicial.report.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.gob.pj.ayacucho.judicial.report.service.DepositoReporteService;
import pe.gob.pj.ayacucho.judicial.report.service.MetadataAuditoriaCliente;
import pe.gob.pj.ayacucho.judicial.security.SecurityContextUtil;

import java.util.UUID;

/**
 * Controlador de descarga de reportes informativos en formato PDF para el beneficiario autenticado.
 * <p>
 * Seguridad y aislamiento:
 * <ul>
 *   <li>Resuelve la identidad exclusivamente desde el claim {@code sub} del JWT validado.</li>
 *   <li>Emite cabeceras de no almacenamiento en caché ({@code Cache-Control: no-store}).</li>
 *   <li>Expone el hash SHA-256 definitivo de los bytes del PDF en la cabecera {@code X-Report-SHA256}.</li>
 * </ul>
 */
@RestController
@Validated
@RequestMapping("/api/v1")
public class MisDepositosReporteController {

    private final DepositoReporteService reporteService;

    public MisDepositosReporteController(DepositoReporteService reporteService) {
        this.reporteService = reporteService;
    }

    @GetMapping("/mis-depositos/reporte-pdf")
    @PreAuthorize("hasRole('BENEFICIARIO') and (hasAuthority('BENEFICIARIO_DEPOSITO_CONSULTAR') or hasAuthority('REPORTE_PROPIO_CONSULTAR'))")
    public ResponseEntity<byte[]> descargarReporteMisDepositos(Authentication auth, HttpServletRequest request) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        String ip = MetadataAuditoriaCliente.ipEnmascarada(request.getRemoteAddr());
        String userAgent = MetadataAuditoriaCliente.userAgentReducido(request.getHeader("User-Agent"));

        var resultado = reporteService.generarReporteConsolidadoMisDepositos(idUsuario, ip, userAgent);

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + resultado.nombreArchivo() + "\"")
                .header("X-Report-SHA256", resultado.sha256Hash())
                .header(HttpHeaders.CACHE_CONTROL, "no-store, no-cache, must-revalidate, max-age=0")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(resultado.pdfBytes());
    }

    @GetMapping("/mis-expedientes/{id}/reporte-pdf")
    @PreAuthorize("hasRole('BENEFICIARIO') and (hasAuthority('BENEFICIARIO_EXPEDIENTE_CONSULTAR') or hasAuthority('REPORTE_PROPIO_CONSULTAR'))")
    public ResponseEntity<byte[]> descargarReporteMisExpedienteDepositos(
            @PathVariable Long id,
            Authentication auth,
            HttpServletRequest request) {
        UUID idUsuario = SecurityContextUtil.getAuthenticatedUserId(auth);
        String ip = MetadataAuditoriaCliente.ipEnmascarada(request.getRemoteAddr());
        String userAgent = MetadataAuditoriaCliente.userAgentReducido(request.getHeader("User-Agent"));

        var resultado = reporteService.generarReporteExpedienteMisDepositos(idUsuario, id, ip, userAgent);

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + resultado.nombreArchivo() + "\"")
                .header("X-Report-SHA256", resultado.sha256Hash())
                .header(HttpHeaders.CACHE_CONTROL, "no-store, no-cache, must-revalidate, max-age=0")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(resultado.pdfBytes());
    }
}
