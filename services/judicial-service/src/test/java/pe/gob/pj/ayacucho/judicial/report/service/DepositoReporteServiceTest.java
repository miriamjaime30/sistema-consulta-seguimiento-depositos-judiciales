package pe.gob.pj.ayacucho.judicial.report.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.PortalBeneficiarioConsultaService;
import pe.gob.pj.ayacucho.judicial.report.domain.AuditoriaReporteDescarga;
import pe.gob.pj.ayacucho.judicial.report.dto.ReporteDepositoItem;
import pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfData;
import pe.gob.pj.ayacucho.judicial.report.repository.AuditoriaReporteDescargaRepository;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Pruebas Unitarias — DepositoReporteService")
class DepositoReporteServiceTest {

    @Mock
    private PortalBeneficiarioConsultaService consultaService;

    @Mock
    private PdfReportGenerator pdfReportGenerator;

    @Mock
    private AuditoriaReporteDescargaRepository auditoriaRepository;

    private DepositoReporteService reporteService;

    @BeforeEach
    void setUp() {
        reporteService = new DepositoReporteService(consultaService, pdfReportGenerator, auditoriaRepository);
    }

    @Test
    @DisplayName("Genera reporte consolidado, calcula SHA-256 de los bytes definitivos y registra auditoría")
    void generarReporteConsolidadoMisDepositos_exitoso() throws Exception {
        UUID idUsuario = UUID.randomUUID();
        ReportePdfData dataMock = new ReportePdfData(
                "Juan Pérez",
                "DNI",
                "12345678",
                "Todos los expedientes asignados",
                null,
                Instant.parse("2026-11-27T10:00:00Z"),
                List.of(new ReporteDepositoItem(1L, "DEP-01", new BigDecimal("100.00"), "PEN", "Depositante",
                        Instant.now(), "EXP-01", "Juzgado", "Secretario", 1L, "APROBADO")),
                Map.of("PEN", new BigDecimal("100.00"))
        );

        byte[] fakePdfBytes = "%PDF-1.4 Fake PDF Content for Testing".getBytes(StandardCharsets.UTF_8);
        String expectedHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(fakePdfBytes));

        when(consultaService.prepararDatosReporte(idUsuario, null)).thenReturn(dataMock);
        when(pdfReportGenerator.generarPdf(dataMock)).thenReturn(fakePdfBytes);

        var resultado = reporteService.generarReporteConsolidadoMisDepositos(idUsuario, "192.168.1.50", "Mozilla/5.0");

        assertThat(resultado).isNotNull();
        assertThat(resultado.pdfBytes()).isEqualTo(fakePdfBytes);
        assertThat(resultado.sha256Hash()).isEqualTo(expectedHash);
        assertThat(resultado.nombreArchivo()).startsWith("reporte_depositos_").endsWith(".pdf");

        ArgumentCaptor<AuditoriaReporteDescarga> captor = ArgumentCaptor.forClass(AuditoriaReporteDescarga.class);
        verify(auditoriaRepository).save(captor.capture());

        AuditoriaReporteDescarga audit = captor.getValue();
        assertThat(audit.getIdUsuario()).isEqualTo(idUsuario);
        assertThat(audit.getTipoReporte()).isEqualTo("MIS_DEPOSITOS_CONSOLIDADO");
        assertThat(audit.getSha256Hash()).isEqualTo(expectedHash);
        assertThat(audit.getResultado()).isEqualTo("EXITOSO");
        assertThat(audit.getTotalRegistros()).isEqualTo(1);
        assertThat(audit.getIdExpediente()).isNull();
        assertThat(audit.getDireccionIp()).isEqualTo("192.168.1.50");
        assertThat(audit.getUserAgent()).isEqualTo("Mozilla/5.0");
    }

    @Test
    @DisplayName("Genera reporte por expediente, registra SIN_DATOS en auditoría cuando no hay depósitos publicados")
    void generarReporteExpedienteMisDepositos_sinDatos() throws Exception {
        UUID idUsuario = UUID.randomUUID();
        Long idExpediente = 45L;
        ReportePdfData dataMock = new ReportePdfData(
                "María Gómez",
                "DNI",
                "87654321",
                "Expediente N° 00045-2026-0-0501-JR-PE-01",
                idExpediente,
                Instant.parse("2026-11-27T10:00:00Z"),
                List.of(),
                Map.of()
        );

        byte[] fakePdfBytes = "%PDF-1.4 Empty Report".getBytes(StandardCharsets.UTF_8);
        String expectedHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(fakePdfBytes));

        when(consultaService.prepararDatosReporte(idUsuario, idExpediente)).thenReturn(dataMock);
        when(pdfReportGenerator.generarPdf(dataMock)).thenReturn(fakePdfBytes);

        var resultado = reporteService.generarReporteExpedienteMisDepositos(idUsuario, idExpediente, "10.0.0.1", "TestClient");

        assertThat(resultado).isNotNull();
        assertThat(resultado.sha256Hash()).isEqualTo(expectedHash);
        assertThat(resultado.nombreArchivo()).contains("_exp_45.pdf");

        ArgumentCaptor<AuditoriaReporteDescarga> captor = ArgumentCaptor.forClass(AuditoriaReporteDescarga.class);
        verify(auditoriaRepository).save(captor.capture());

        AuditoriaReporteDescarga audit = captor.getValue();
        assertThat(audit.getIdUsuario()).isEqualTo(idUsuario);
        assertThat(audit.getTipoReporte()).isEqualTo("MIS_EXPEDIENTE_DEPOSITOS");
        assertThat(audit.getResultado()).isEqualTo("SIN_DATOS");
        assertThat(audit.getTotalRegistros()).isEqualTo(0);
        assertThat(audit.getIdExpediente()).isEqualTo(idExpediente);
    }
}
