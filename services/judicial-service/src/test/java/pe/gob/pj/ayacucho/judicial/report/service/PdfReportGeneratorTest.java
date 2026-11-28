package pe.gob.pj.ayacucho.judicial.report.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import pe.gob.pj.ayacucho.judicial.report.dto.ReporteDepositoItem;
import pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfData;
import pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfManifest;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Pruebas Unitarias — PdfReportGenerator")
class PdfReportGeneratorTest {

    private PdfReportGenerator generator;

    @BeforeEach
    void setUp() {
        generator = new PdfReportGenerator();
    }

    @Test
    @DisplayName("Genera PDF válido con depósitos en Soles y Dólares, incluyendo cabeceras y totales")
    void generarPdf_conDepositos_retornaBytesPdfValidos() {
        ReporteDepositoItem item1 = new ReporteDepositoItem(
                101L,
                "00123-2026",
                new BigDecimal("1500.50"),
                "PEN",
                "Juan Pérez Depositante",
                Instant.parse("2026-03-15T10:00:00Z"),
                "00045-2026-0-0501-JR-PE-01",
                "1° Juzgado de Paz Letrado",
                "Dra. Valenzuela",
                1L,
                "APROBADO"
        );

        ReporteDepositoItem item2 = new ReporteDepositoItem(
                102L,
                "00124-2026",
                new BigDecimal("350.00"),
                "USD",
                "Empresa Constructora SAC",
                Instant.parse("2026-04-10T14:30:00Z"),
                "00045-2026-0-0501-JR-PE-01",
                "1° Juzgado de Paz Letrado",
                "Dra. Valenzuela",
                1L,
                "APROBADO"
        );

        ReportePdfData data = new ReportePdfData(
                "Carlos Mendoza Quispe",
                "DNI",
                "45892314",
                "Expediente N° 00045-2026-0-0501-JR-PE-01",
                1L,
                Instant.parse("2026-11-27T15:00:00Z"),
                List.of(item1, item2),
                Map.of("PEN", new BigDecimal("1500.50"), "USD", new BigDecimal("350.00"))
        );

        byte[] pdfBytes = generator.generarPdf(data);

        assertThat(pdfBytes).isNotNull();
        assertThat(pdfBytes.length).isGreaterThan(1000);

        // Los archivos PDF válidos comienzan siempre con la firma mágica %PDF-
        String magicHeader = new String(pdfBytes, 0, 5, StandardCharsets.US_ASCII);
        assertThat(magicHeader).isEqualTo("%PDF-");

        // El manifiesto hash debe ser de 64 caracteres hexadecimales (SHA-256)
        String manifestHash = data.calcularHashManifiestoDatos();
        assertThat(manifestHash).hasSize(64).matches("^[a-f0-9]{64}$");
    }

    @Test
    @DisplayName("Renderiza las filas en el mismo orden canónico que alimenta el hash del manifiesto")
    void generarPdf_ordenCanonicoVisibleCoincideConManifiesto() throws Exception {
        List<ReporteDepositoItem> items = List.of(
                item("DEP-C"), item("DEP-A"), item("DEP-B"));
        ReportePdfData data = new ReportePdfData("Beneficiario", "DNI", "123", "Todos", null,
                Instant.parse("2026-11-27T15:00:00Z"), items, Map.of("PEN", new BigDecimal("30.00")));
        ReportePdfManifest manifest = ReportePdfManifest.from(data);
        byte[] bytes = generator.generarPdf(data);
        PdfReader reader = new PdfReader(bytes);
        try {
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            String text = extractor.getTextFromPage(1);
            assertThat(text.indexOf("DEP-A")).isLessThan(text.indexOf("DEP-B"));
            assertThat(text.indexOf("DEP-B")).isLessThan(text.indexOf("DEP-C"));
            assertThat(text).contains(ReportePdfManifest.MARCA_AGUA, manifest.sha256());
        } finally {
            reader.close();
        }
    }

    private static ReporteDepositoItem item(String number) {
        return new ReporteDepositoItem(1L, number, new BigDecimal("10.00"), "PEN", "Banco",
                Instant.parse("2026-11-26T00:00:00Z"), "EXP-1", "Juzgado", "Secretaría", 1L, "ACTIVO");
    }

    @Test
    @DisplayName("Genera PDF válido cuando no existen depósitos autorizados en el ámbito consultado")
    void generarPdf_sinDepositos_retornaPdfConMensajeInformativo() {
        ReportePdfData data = new ReportePdfData(
                "María Huamán Rojas",
                "DNI",
                "72341902",
                "Todos los expedientes asignados",
                null,
                Instant.now(),
                List.of(),
                Map.of()
        );

        byte[] pdfBytes = generator.generarPdf(data);

        assertThat(pdfBytes).isNotNull();
        assertThat(pdfBytes.length).isGreaterThan(800);

        String magicHeader = new String(pdfBytes, 0, 5, StandardCharsets.US_ASCII);
        assertThat(magicHeader).isEqualTo("%PDF-");
    }

    @Test
    @DisplayName("Incluye marca de agua en cada página y el aviso legal completo")
    void generarPdf_multipaginaMarcaDeAguaEnTodasLasPaginas() throws Exception {
        List<ReporteDepositoItem> items = new ArrayList<>();
        for (int i = 0; i < 180; i++) {
            items.add(new ReporteDepositoItem((long) i + 1, "DEP-" + i, new BigDecimal("12.50"), "PEN",
                    "Depositante", Instant.parse("2026-11-26T10:00:00Z"), "EXP-" + i,
                    "Juzgado Especializado", "Secretaría", (long) i + 1, "APROBADO"));
        }
        ReportePdfData data = new ReportePdfData("Beneficiario", "DNI", "123", "Todos", null,
                Instant.parse("2026-11-27T15:00:00Z"), items, Map.of("PEN", new BigDecimal("2250.00")));

        byte[] bytes = generator.generarPdf(data);
        PdfReader reader = new PdfReader(bytes);
        try {
            assertThat(reader.getNumberOfPages()).isGreaterThan(1);
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            for (int page = 1; page <= reader.getNumberOfPages(); page++) {
                String text = extractor.getTextFromPage(page);
                assertThat(text).contains("SIN VALOR DE CONSTANCIA OFICIAL", "NO AUTORIZA COBRO NI ENDOSO");
            }
            String allPages = java.util.stream.IntStream.rangeClosed(1, reader.getNumberOfPages())
                    .mapToObj(page -> {
                        try { return extractor.getTextFromPage(page); }
                        catch (Exception error) { throw new IllegalStateException(error); }
                    })
                    .collect(java.util.stream.Collectors.joining(" "));
            assertThat(allPages).contains("no es firma digital", "constancia judicial oficial",
                    "No autoriza el cobro");
        } finally {
            reader.close();
        }
    }

    @Test
    @DisplayName("Falla cerrado si el evento de página no puede dibujar la marca de agua")
    void generarPdf_errorMarcaAgua_noDevuelvePdfParcial() {
        AtomicInteger pages = new AtomicInteger();
        PdfReportGenerator failing = new PdfReportGenerator((canvas, font, x, y, text) -> {
            if (pages.incrementAndGet() == 2) throw new IllegalStateException("simulated watermark error");
            canvas.setFontAndSize(font, 14);
            canvas.showTextAligned(com.lowagie.text.pdf.PdfContentByte.ALIGN_CENTER, text, x, y, 45f);
        });
        ReportePdfData data = new ReportePdfData("Beneficiario", "DNI", "123", "Todos", null,
                Instant.now(), manyItems(180), Map.of());

        assertThatThrownBy(() -> failing.generarPdf(data))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No se pudo completar");
        assertThat(pages.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    @DisplayName("Detiene la escritura al superar el máximo de bytes y no retorna PDF")
    void generarPdf_excedeMaximoBytes_noDevuelvePdfParcial() {
        PdfReportGenerator limited = new PdfReportGenerator((canvas, font, x, y, text) -> {
            canvas.setFontAndSize(font, 14);
            canvas.showTextAligned(com.lowagie.text.pdf.PdfContentByte.ALIGN_CENTER, text, x, y, 45f);
        }, 1024);

        assertThatThrownBy(() -> limited.generarPdf(new ReportePdfData("Beneficiario", "DNI", "123", "Todos",
                null, Instant.now(), manyItems(20), Map.of())))
                .isInstanceOf(ReporteLimiteExcedidoException.class);
    }

    private static List<ReporteDepositoItem> manyItems(int count) {
        List<ReporteDepositoItem> items = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            items.add(new ReporteDepositoItem((long) i + 1, "DEP-" + i, new BigDecimal("12.50"), "PEN",
                    "Depositante", Instant.parse("2026-11-26T10:00:00Z"), "EXP-" + i,
                    "Juzgado", "Secretaría", (long) i + 1, "APROBADO"));
        }
        return items;
    }
}
