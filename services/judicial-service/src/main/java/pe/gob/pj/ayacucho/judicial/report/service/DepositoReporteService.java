package pe.gob.pj.ayacucho.judicial.report.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.PortalBeneficiarioConsultaService;
import pe.gob.pj.ayacucho.judicial.report.config.ReportePdfProperties;
import pe.gob.pj.ayacucho.judicial.report.domain.AuditoriaReporteDescarga;
import pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfData;
import pe.gob.pj.ayacucho.judicial.report.repository.AuditoriaReporteDescargaRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.concurrent.Semaphore;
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
    private final ReportePdfProperties properties;
    private final Semaphore generaciones;

    public DepositoReporteService(PortalBeneficiarioConsultaService consultaService,
                                  PdfReportGenerator pdfReportGenerator,
                                  AuditoriaReporteDescargaRepository auditoriaRepository) {
        this(consultaService, pdfReportGenerator, auditoriaRepository, new ReportePdfProperties());
    }

    @Autowired
    public DepositoReporteService(PortalBeneficiarioConsultaService consultaService,
                                  PdfReportGenerator pdfReportGenerator,
                                  AuditoriaReporteDescargaRepository auditoriaRepository,
                                  ReportePdfProperties properties) {
        this.consultaService = consultaService;
        this.pdfReportGenerator = pdfReportGenerator;
        this.auditoriaRepository = auditoriaRepository;
        this.properties = properties;
        this.generaciones = new Semaphore(properties.getMaxGeneracionesConcurrentes());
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
        // Admission must bound database work as well as in-memory PDF rendering.
        if (!generaciones.tryAcquire()) {
            registrarAuditoria(idUsuario, tipoReporte, null, "ERROR_CONCURRENCIA",
                    0, idExpediente, direccionIp, userAgent);
            throw new ReporteConcurrenciaExcedidaException();
        }

        try {
            // The read-only transaction ends when this method returns; render remains outside it.
            ReportePdfData datosReporte;
            try {
                datosReporte = consultaService.prepararDatosReporte(idUsuario, idExpediente);
            } catch (ReporteLimiteExcedidoException limitFailure) {
                registrarAuditoria(idUsuario, tipoReporte, null, "ERROR_LIMITE_RECURSOS",
                        properties.getMaxRegistros() + 1, idExpediente, direccionIp, userAgent);
                throw limitFailure;
            }

            // Renderizado en memoria RAM, después de cerrar la transacción de lectura.
            int totalRegistros = datosReporte.items() == null ? 0 : datosReporte.items().size();
            if (totalRegistros > properties.getMaxRegistros()) {
                registrarAuditoria(idUsuario, tipoReporte, null, "ERROR_LIMITE_REGISTROS", totalRegistros,
                        idExpediente, direccionIp, userAgent);
                throw new ReporteLimiteExcedidoException();
            }

            byte[] pdfBytes;
            try {
                pdfBytes = pdfReportGenerator.generarPdf(datosReporte);
            } catch (RuntimeException renderFailure) {
                registrarAuditoria(idUsuario, tipoReporte, null, "ERROR_GENERACION", totalRegistros,
                        idExpediente, direccionIp, userAgent);
                throw renderFailure;
            }

            // Cálculo de SHA-256 sobre el PDF completo y registro de auditoría antes de admitir otro trabajo.
            String sha256Definitivo = calcularSha256(pdfBytes);
            String resultado = totalRegistros == 0 ? "SIN_DATOS" : "EXITOSO";
            registrarAuditoria(idUsuario, tipoReporte, sha256Definitivo, resultado, totalRegistros,
                    idExpediente, direccionIp, userAgent);

            String timestamp = FORMATO_FECHA_ARCHIVO.format(datosReporte.fechaEmision().atZone(ZONA_PERU));
            String sufijo = idExpediente != null ? ("_exp_" + idExpediente) : "";
            String nombreArchivo = "reporte_depositos_" + timestamp + sufijo + ".pdf";

            return new ReporteDescargaResultado(pdfBytes, sha256Definitivo, nombreArchivo);
        } finally {
            generaciones.release();
        }
    }

    @Transactional
    public void registrarAuditoria(UUID idUsuario, String tipoReporte, String sha256, String resultado,
                                   int totalRegistros, Long idExpediente, String direccionIp, String userAgent) {
        AuditoriaReporteDescarga auditoria = new AuditoriaReporteDescarga(
                idUsuario, tipoReporte, sha256, resultado, totalRegistros, idExpediente, direccionIp, userAgent
        );
        auditoriaRepository.insertarAppendOnly(
                auditoria.getIdUsuario(),
                auditoria.getTipoReporte(),
                auditoria.getSha256Hash(),
                auditoria.getResultado(),
                auditoria.getTotalRegistros(),
                auditoria.getIdExpediente(),
                auditoria.getFechaDescarga(),
                auditoria.getDireccionIp(),
                auditoria.getUserAgent()
        );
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
