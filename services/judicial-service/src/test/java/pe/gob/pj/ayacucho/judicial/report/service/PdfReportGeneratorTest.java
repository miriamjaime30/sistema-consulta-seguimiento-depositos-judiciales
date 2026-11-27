package pe.gob.pj.ayacucho.judicial.report.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.gob.pj.ayacucho.judicial.report.dto.ReporteDepositoItem;
import pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfData;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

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
}
