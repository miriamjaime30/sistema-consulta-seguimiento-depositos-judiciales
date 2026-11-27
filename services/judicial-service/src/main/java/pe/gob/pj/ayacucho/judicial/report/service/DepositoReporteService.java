package pe.gob.pj.ayacucho.judicial.report.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.PortalBeneficiarioConsultaService;
import pe.gob.pj.ayacucho.judicial.report.domain.AuditoriaReporteDescarga;
import pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfData;
import pe.gob.pj.ayacucho.judicial.report.repository.AuditoriaReporteDescargaRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Servicio orquestador de reportes informativos PDF de depósitos judiciales para el beneficiario.
 * <p>
 * Garantiza:
 * <ul>
 *   <li>Lectura transaccional rápida en base de datos bajo {@code @Transactional(readOnly = true)}</li>
 *   <li>Liberación de la conexión del pool antes del renderizado PDF en memoria</li>
 *   <li>Cálculo de SHA-256 sobre los bytes definitivos del PDF generado</li>
 *   <li>Auditoría inmutable de la solicitud de descarga</li>
 * </ul>
 */
@Service
public class DepositoReporteService {

    private static final DateTimeFormatter FORMATO_FECHA_ARCHIVO = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private static final ZoneId ZONA_PERU = ZoneId.of("America/Lima");

    private final PortalBeneficiarioConsultaService consultaService;
    private final PdfReportGenerator pdfReportGenerator;
    private final AuditoriaReporteDescargaRepository auditoriaRepository;

    public DepositoReporteService(PortalBeneficiarioConsultaService consultaService,
                                  PdfReportGenerator pdfReportGenerator,
                                  AuditoriaReporteDescargaRepository auditoriaRepository) {
        this.consultaService = consultaService;
        this.pdfReportGenerator = pdfReportGenerator;
        this.auditoriaRepository = auditoriaRepository;
    }

    public ReporteDescargaResultado generarReporteConsolidadoMisDepositos(
            UUID idUsuario, String direccionIp, String userAgent) {
        return generarReporte(idUsuario, null, "MIS_DEPOSITOS_CONSOLIDADO", direccionIp, userAgent);
    }

    public ReporteDescargaResultado generarReporteExpedienteMisDepositos(
            UUID idUsuario, Long idExpediente, String direccionIp, String userAgent) {
        return generarReporte(idUsuario, idExpediente, "MIS_EXPEDIENTE_DEPOSITOS", direccionIp, userAgent);
    }

    private ReporteDescargaResultado generarReporte(
            UUID idUsuario, Long idExpediente, String tipoReporte, String direccionIp, String userAgent) {
        // 1. Obtener datos estructurados dentro de transacción read-only (la transacción cierra al retornar)
        ReportePdfData datosReporte = consultaService.prepararDatosReporte(idUsuario, idExpediente);

        // 2. Renderizado en memoria RAM (fuera de transacción de BD, sin retener conexión)
        byte[] pdfBytes = pdfReportGenerator.generarPdf(datosReporte);

        // 3. Cálculo de SHA-256 de los bytes definitivos del PDF
        String sha256Definitivo = calcularSha256(pdfBytes);

        // 4. Registro inmutable de auditoría
        String resultado = (datosReporte.items() == null || datosReporte.items().isEmpty()) ? "SIN_DATOS" : "EXITOSO";
        int totalRegistros = datosReporte.items() != null ? datosReporte.items().size() : 0;

        registrarAuditoria(idUsuario, tipoReporte, sha256Definitivo, resultado, totalRegistros, idExpediente, direccionIp, userAgent);

        // 5. Nombre sugerido de archivo para Content-Disposition
        String timestamp = FORMATO_FECHA_ARCHIVO.format(datosReporte.fechaEmision().atZone(ZONA_PERU));
        String sufijo = idExpediente != null ? ("_exp_" + idExpediente) : "";
        String nombreArchivo = "reporte_depositos_" + timestamp + sufijo + ".pdf";

        return new ReporteDescargaResultado(pdfBytes, sha256Definitivo, nombreArchivo);
    }

    @Transactional
    public void registrarAuditoria(UUID idUsuario, String tipoReporte, String sha256, String resultado,
                                   int totalRegistros, Long idExpediente, String direccionIp, String userAgent) {
        AuditoriaReporteDescarga auditoria = new AuditoriaReporteDescarga(
                idUsuario, tipoReporte, sha256, resultado, totalRegistros, idExpediente, direccionIp, userAgent
        );
        auditoriaRepository.save(auditoria);
    }

    private String calcularSha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo SHA-256 no disponible", e);
        }
    }

    public record ReporteDescargaResultado(byte[] pdfBytes, String sha256Hash, String nombreArchivo) {
    }
}
