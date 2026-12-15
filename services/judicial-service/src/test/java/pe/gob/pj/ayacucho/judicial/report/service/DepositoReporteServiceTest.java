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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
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
                "DNI-TEST-001",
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

        verify(auditoriaRepository).insertarAppendOnly(
                eq(idUsuario),
                eq("MIS_DEPOSITOS_CONSOLIDADO"),
                eq(expectedHash),
                eq("EXITOSO"),
                eq(1),
                isNull(),
                any(Instant.class),
                eq("192.168.1.50"),
                eq("Mozilla/5.0")
        );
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

        verify(auditoriaRepository).insertarAppendOnly(
                eq(idUsuario),
                eq("MIS_EXPEDIENTE_DEPOSITOS"),
                eq(expectedHash),
                eq("SIN_DATOS"),
                eq(0),
                eq(idExpediente),
                any(Instant.class),
                eq("10.0.0.1"),
                eq("TestClient")
        );
    }

    @Test
    @DisplayName("No entrega PDF ni hash cuando falla el renderizado y registra resultado de error")
    void generarReporte_falloRenderizado_auditaErrorSinHash() {
        UUID userId = UUID.randomUUID();
        ReportePdfData data = new ReportePdfData("Ana", "DNI", "DNI-TEST-001", "Ámbito", null,
                Instant.parse("2026-11-27T10:00:00Z"), List.of(), Map.of());
        when(consultaService.prepararDatosReporte(userId, null)).thenReturn(data);
        when(pdfReportGenerator.generarPdf(data)).thenThrow(new ReporteLimiteExcedidoException());

        assertThatThrownBy(() -> reporteService.generarReporteConsolidadoMisDepositos(userId, null, null))
                .isInstanceOf(ReporteLimiteExcedidoException.class);

        verify(auditoriaRepository).insertarAppendOnly(
                eq(userId),
                eq("MIS_DEPOSITOS_CONSOLIDADO"),
                isNull(),
                eq("ERROR_GENERACION"),
                eq(0),
                isNull(),
                any(Instant.class),
                isNull(),
                isNull()
        );
    }

    @Test
    @DisplayName("Rechaza límite de registros antes de renderizar y audita la operación")
    void generarReporte_excedeLimiteRegistros() {
        UUID userId = UUID.randomUUID();
        ReportePdfData data = new ReportePdfData("Ana", "DNI", "DNI-TEST-001", "Ámbito", null,
                Instant.parse("2026-11-27T10:00:00Z"), List.of(
                new ReporteDepositoItem(1L, "D1", BigDecimal.ONE, "PEN", "A", Instant.now(), "E", "J", "S", 1L, "OK"),
                new ReporteDepositoItem(2L, "D2", BigDecimal.ONE, "PEN", "A", Instant.now(), "E", "J", "S", 1L, "OK")
        ), Map.of("PEN", BigDecimal.valueOf(2)));
        pe.gob.pj.ayacucho.judicial.report.config.ReportePdfProperties smallLimits =
                new pe.gob.pj.ayacucho.judicial.report.config.ReportePdfProperties();
        smallLimits.setMaxRegistros(1);
        smallLimits.setMaxCandidatos(1);
        DepositoReporteService limitedService = new DepositoReporteService(
                consultaService, pdfReportGenerator, auditoriaRepository, smallLimits);
        when(consultaService.prepararDatosReporte(userId, null)).thenReturn(data);

        assertThatThrownBy(() -> limitedService.generarReporteConsolidadoMisDepositos(userId, null, null))
                .isInstanceOf(ReporteLimiteExcedidoException.class);

        verify(pdfReportGenerator, never()).generarPdf(any());
        verify(auditoriaRepository).insertarAppendOnly(
                eq(userId),
                eq("MIS_DEPOSITOS_CONSOLIDADO"),
                isNull(),
                eq("ERROR_LIMITE_REGISTROS"),
                eq(2),
                isNull(),
                any(Instant.class),
                isNull(),
                isNull()
        );
    }

    @Test
    @DisplayName("Limita concurrencia y registra el rechazo sin bloquear otra generación")
    void generarReporte_limitaConcurrencia() throws Exception {
        UUID userId = UUID.randomUUID();
        ReportePdfData data = new ReportePdfData("Ana", "DNI", "DNI-TEST-001", "Ámbito", null,
                Instant.parse("2026-11-27T10:00:00Z"), List.of(), Map.of());
        var singleGeneration = new pe.gob.pj.ayacucho.judicial.report.config.ReportePdfProperties();
        singleGeneration.setMaxGeneracionesConcurrentes(1);
        DepositoReporteService limitedService = new DepositoReporteService(
                consultaService, pdfReportGenerator, auditoriaRepository, singleGeneration);
        CountDownLatch rendering = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(consultaService.prepararDatosReporte(userId, null)).thenReturn(data);
        when(pdfReportGenerator.generarPdf(data)).thenAnswer(invocation -> {
            rendering.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("render timeout");
            return "%PDF".getBytes(StandardCharsets.UTF_8);
        });

        CompletableFuture<DepositoReporteService.ReporteDescargaResultado> first = CompletableFuture.supplyAsync(
                () -> limitedService.generarReporteConsolidadoMisDepositos(userId, null, null));
        assertThat(rendering.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            assertThatThrownBy(() -> limitedService.generarReporteConsolidadoMisDepositos(userId, null, null))
                    .isInstanceOf(ReporteConcurrenciaExcedidaException.class);
        } finally {
            release.countDown();
        }
        assertThat(first.get(5, TimeUnit.SECONDS).pdfBytes()).isEqualTo("%PDF".getBytes(StandardCharsets.UTF_8));
        verify(consultaService, times(1)).prepararDatosReporte(userId, null);
        verify(auditoriaRepository, times(2)).insertarAppendOnly(
                eq(userId), eq("MIS_DEPOSITOS_CONSOLIDADO"), any(), any(), any(), isNull(), any(Instant.class), isNull(), isNull());
    }

    @Test
    @DisplayName("Libera el permiso de admisión si falla la consulta read-only")
    void generarReporte_liberaPermisoCuandoFallaConsulta() {
        UUID userId = UUID.randomUUID();
        ReportePdfData data = new ReportePdfData("Ana", "DNI", "DNI-TEST-001", "Ámbito", null,
                Instant.parse("2026-11-27T10:00:00Z"), List.of(), Map.of());
        when(consultaService.prepararDatosReporte(userId, null))
                .thenThrow(new IllegalStateException("consulta fallida"))
                .thenReturn(data);
        when(pdfReportGenerator.generarPdf(data)).thenReturn("%PDF".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> reporteService.generarReporteConsolidadoMisDepositos(userId, null, null))
                .isInstanceOf(IllegalStateException.class);
        assertThat(reporteService.generarReporteConsolidadoMisDepositos(userId, null, null).pdfBytes())
                .isEqualTo("%PDF".getBytes(StandardCharsets.UTF_8));

        verify(consultaService, times(2)).prepararDatosReporte(userId, null);
        verify(pdfReportGenerator).generarPdf(data);
    }

    @Test
    @DisplayName("Mantiene el permiso ocupado hasta completar la auditoría exitosa")
    void generarReporte_conservaPermisoHastaFinalizarAuditoria() throws Exception {
        UUID userId = UUID.randomUUID();
        ReportePdfData data = new ReportePdfData("Ana", "DNI", "DNI-TEST-001", "Ámbito", null,
                Instant.parse("2026-11-27T10:00:00Z"), List.of(), Map.of());
        var onePermit = new pe.gob.pj.ayacucho.judicial.report.config.ReportePdfProperties();
        onePermit.setMaxGeneracionesConcurrentes(1);
        DepositoReporteService limitedService = new DepositoReporteService(
                consultaService, pdfReportGenerator, auditoriaRepository, onePermit);
        CountDownLatch auditStarted = new CountDownLatch(1);
        CountDownLatch releaseAudit = new CountDownLatch(1);
        AtomicInteger auditCalls = new AtomicInteger();
        when(consultaService.prepararDatosReporte(userId, null)).thenReturn(data);
        when(pdfReportGenerator.generarPdf(data)).thenReturn("%PDF".getBytes(StandardCharsets.UTF_8));
        doAnswer(invocation -> {
            if (auditCalls.incrementAndGet() == 1) {
                auditStarted.countDown();
                if (!releaseAudit.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("audit timeout");
            }
            return null;
        }).when(auditoriaRepository).insertarAppendOnly(
                any(), any(), any(), any(), any(), any(), any(), any(), any());

        CompletableFuture<DepositoReporteService.ReporteDescargaResultado> first = CompletableFuture.supplyAsync(
                () -> limitedService.generarReporteConsolidadoMisDepositos(userId, null, null));
        assertThat(auditStarted.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            assertThatThrownBy(() -> limitedService.generarReporteConsolidadoMisDepositos(userId, null, null))
                    .isInstanceOf(ReporteConcurrenciaExcedidaException.class);
            verify(consultaService, times(1)).prepararDatosReporte(userId, null);
        } finally {
            releaseAudit.countDown();
        }
        assertThat(first.get(5, TimeUnit.SECONDS).pdfBytes()).isEqualTo("%PDF".getBytes(StandardCharsets.UTF_8));
        verify(auditoriaRepository, times(2)).insertarAppendOnly(
                eq(userId), eq("MIS_DEPOSITOS_CONSOLIDADO"), any(), any(), any(), isNull(), any(Instant.class), isNull(), isNull());
    }

    @Test
    @DisplayName("Si falla el registro de auditoría, propaga la excepción y no entrega respuesta engañosa")
    void generarReporte_falloAuditoria_propagaExcepcion() {
        UUID userId = UUID.randomUUID();
        ReportePdfData data = new ReportePdfData("Ana", "DNI", "DNI-TEST-001", "Ámbito", null,
                Instant.parse("2026-11-27T10:00:00Z"), List.of(), Map.of());
        when(consultaService.prepararDatosReporte(userId, null)).thenReturn(data);
        when(pdfReportGenerator.generarPdf(data)).thenReturn("%PDF".getBytes(StandardCharsets.UTF_8));
        doThrow(new org.springframework.dao.InvalidDataAccessResourceUsageException("permission denied"))
                .when(auditoriaRepository)
                .insertarAppendOnly(any(), any(), any(), any(), any(), any(), any(), any(), any());

        assertThatThrownBy(() -> reporteService.generarReporteConsolidadoMisDepositos(userId, null, null))
                .isInstanceOf(org.springframework.dao.InvalidDataAccessResourceUsageException.class);
    }
}
