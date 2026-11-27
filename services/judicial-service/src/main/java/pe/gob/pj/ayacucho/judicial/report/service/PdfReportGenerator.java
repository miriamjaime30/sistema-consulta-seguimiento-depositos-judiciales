package pe.gob.pj.ayacucho.judicial.report.service;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;
import org.springframework.stereotype.Component;
import pe.gob.pj.ayacucho.judicial.report.dto.ReporteDepositoItem;
import pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfData;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Componente stateless encargado del renderizado en memoria de reportes informativos en formato PDF
 * mediante OpenPDF.
 */
@Component
public class PdfReportGenerator {

    private static final ZoneId ZONA_HORARIA_PERU = ZoneId.of("America/Lima");
    private static final DateTimeFormatter FORMATO_FECHA_HORA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");
    private static final DateTimeFormatter FORMATO_FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private static final Color COLOR_PRIMARIO = new Color(24, 43, 73);      // Azul institucional oscuro
    private static final Color COLOR_SECUNDARIO = new Color(51, 65, 85);    // Slate oscuro
    private static final Color COLOR_FONDO_CABECERA = new Color(30, 58, 102);
    private static final Color COLOR_FILA_PAR = new Color(248, 250, 252);
    private static final Color COLOR_FILA_IMPAR = Color.WHITE;
    private static final Color COLOR_BORDE = new Color(226, 232, 240);
    private static final Color COLOR_MARCA_AGUA = new Color(220, 220, 220);

    private static final Font FONT_TITULO_PJ = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 12, COLOR_PRIMARIO);
    private static final Font FONT_SUBTITULO = FontFactory.getFont(FontFactory.HELVETICA, 9, COLOR_SECUNDARIO);
    private static final Font FONT_TITULO_DOC = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 13, COLOR_PRIMARIO);
    private static final Font FONT_ETIQUETA = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8, COLOR_SECUNDARIO);
    private static final Font FONT_VALOR = FontFactory.getFont(FontFactory.HELVETICA, 8, Color.BLACK);
    private static final Font FONT_TABLA_HEAD = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 7.5f, Color.WHITE);
    private static final Font FONT_TABLA_BODY = FontFactory.getFont(FontFactory.HELVETICA, 7.5f, Color.BLACK);
    private static final Font FONT_TABLA_MONTO = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 7.5f, COLOR_PRIMARIO);
    private static final Font FONT_AVISO_LEGAL = FontFactory.getFont(FontFactory.HELVETICA_OBLIQUE, 6.5f, Color.DARK_GRAY);

    public byte[] generarPdf(ReportePdfData data) {
        Document document = new Document(PageSize.A4, 36, 36, 48, 48);
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            String manifestHash = data.calcularHashManifiestoDatos();
            writer.setPageEvent(new ReportePageEventHelper(manifestHash));

            document.open();

            // 1. Encabezado Institucional
            agregarEncabezado(document);

            // 2. Ficha de Datos del Beneficiario y Ámbito
            agregarFichaBeneficiario(document, data);

            // 3. Tabla de Depósitos Judiciales
            agregarTablaDepositos(document, data);

            // 4. Resumen de Totales por Moneda
            agregarResumenTotales(document, data);

            // 5. Manifiesto Criptográfico y Aviso Legal
            agregarAvisoIntegridadYLegal(document, manifestHash);

            document.close();
            return out.toByteArray();
        } catch (DocumentException e) {
            throw new IllegalStateException("Error al construir el documento PDF de reporte informativo", e);
        }
    }

    private void agregarEncabezado(Document document) throws DocumentException {
        Paragraph pPj = new Paragraph("CORTE SUPERIOR DE JUSTICIA DE AYACUCHO", FONT_TITULO_PJ);
        pPj.setAlignment(Element.ALIGN_CENTER);
        document.add(pPj);

        Paragraph pSistema = new Paragraph("SISTEMA DE CONSULTA Y SEGUIMIENTO DE DEPÓSITOS JUDICIALES", FONT_SUBTITULO);
        pSistema.setAlignment(Element.ALIGN_CENTER);
        pSistema.setSpacingAfter(4);
        document.add(pSistema);

        Paragraph pTitulo = new Paragraph("REPORTE INFORMATIVO DE DEPÓSITOS JUDICIALES", FONT_TITULO_DOC);
        pTitulo.setAlignment(Element.ALIGN_CENTER);
        pTitulo.setSpacingAfter(12);
        document.add(pTitulo);
    }

    private void agregarFichaBeneficiario(Document document, ReportePdfData data) throws DocumentException {
        PdfPTable table = new PdfPTable(2);
        table.setWidthPercentage(100);
        table.setWidths(new float[]{50f, 50f});
        table.setSpacingAfter(10);

        String fechaEmisionStr = FORMATO_FECHA_HORA.format(data.fechaEmision().atZone(ZONA_HORARIA_PERU)) + " (UTC-5)";

        table.addCell(crearCeldaDato("BENEFICIARIO:", data.beneficiarioNombreCompleto()));
        table.addCell(crearCeldaDato("DOCUMENTO:", data.beneficiarioTipoDocumento() + " " + data.beneficiarioNumeroDocumento()));
        table.addCell(crearCeldaDato("ÁMBITO:", data.ambitoConsulta()));
        table.addCell(crearCeldaDato("EMISIÓN:", fechaEmisionStr));

        document.add(table);
    }

    private PdfPCell crearCeldaDato(String etiqueta, String valor) {
        Phrase phrase = new Phrase();
        phrase.add(new Phrase(etiqueta + " ", FONT_ETIQUETA));
        phrase.add(new Phrase(valor != null ? valor : "-", FONT_VALOR));

        PdfPCell cell = new PdfPCell(phrase);
        cell.setPadding(4);
        cell.setBorderColor(COLOR_BORDE);
        cell.setBackgroundColor(COLOR_FILA_PAR);
        return cell;
    }

    private void agregarTablaDepositos(Document document, ReportePdfData data) throws DocumentException {
        PdfPTable table = new PdfPTable(6);
        table.setWidthPercentage(100);
        table.setWidths(new float[]{18f, 22f, 22f, 13f, 8f, 17f});
        table.setSpacingAfter(10);
        table.setHeaderRows(1);

        // Cabeceras
        agregarCeldaCabecera(table, "N° DEPÓSITO");
        agregarCeldaCabecera(table, "EXPEDIENTE");
        agregarCeldaCabecera(table, "ÓRGANO JURISDICCIONAL");
        agregarCeldaCabecera(table, "FECHA BANCO");
        agregarCeldaCabecera(table, "MONEDA");
        agregarCeldaCabecera(table, "MONTO");

        if (data.items() == null || data.items().isEmpty()) {
            PdfPCell cellEmpty = new PdfPCell(new Phrase(
                    "A la fecha de emisión de este reporte, no se registran depósitos judiciales autorizados y publicados para el beneficiario en el ámbito consultado.",
                    FONT_TABLA_BODY));
            cellEmpty.setColspan(6);
            cellEmpty.setPadding(10);
            cellEmpty.setHorizontalAlignment(Element.ALIGN_CENTER);
            cellEmpty.setBorderColor(COLOR_BORDE);
            table.addCell(cellEmpty);
        } else {
            int rowIndex = 0;
            DecimalFormat df = new DecimalFormat("#,##0.00", new DecimalFormatSymbols(Locale.US));

            for (ReporteDepositoItem item : data.items()) {
                Color bg = (rowIndex % 2 == 0) ? COLOR_FILA_IMPAR : COLOR_FILA_PAR;
                String fechaBancoStr = item.fechaEmision() != null ? FORMATO_FECHA.format(item.fechaEmision().atZone(ZONA_HORARIA_PERU)) : "-";
                String montoStr = item.monto() != null ? df.format(item.monto()) : "0.00";

                agregarCeldaFila(table, item.numeroDeposito(), bg, Element.ALIGN_CENTER, FONT_TABLA_BODY);
                agregarCeldaFila(table, item.numeroExpediente(), bg, Element.ALIGN_LEFT, FONT_TABLA_BODY);
                agregarCeldaFila(table, item.organoJurisdiccional(), bg, Element.ALIGN_LEFT, FONT_TABLA_BODY);
                agregarCeldaFila(table, fechaBancoStr, bg, Element.ALIGN_CENTER, FONT_TABLA_BODY);
                agregarCeldaFila(table, item.moneda(), bg, Element.ALIGN_CENTER, FONT_TABLA_BODY);
                agregarCeldaFila(table, montoStr, bg, Element.ALIGN_RIGHT, FONT_TABLA_MONTO);

                rowIndex++;
            }
        }

        document.add(table);
    }

    private void agregarCeldaCabecera(PdfPTable table, String texto) {
        PdfPCell cell = new PdfPCell(new Phrase(texto, FONT_TABLA_HEAD));
        cell.setBackgroundColor(COLOR_FONDO_CABECERA);
        cell.setHorizontalAlignment(Element.ALIGN_CENTER);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setPadding(5);
        cell.setBorderColor(COLOR_FONDO_CABECERA);
        table.addCell(cell);
    }

    private void agregarCeldaFila(PdfPTable table, String texto, Color fondo, int alineacion, Font fuente) {
        PdfPCell cell = new PdfPCell(new Phrase(texto != null ? texto : "-", fuente));
        cell.setBackgroundColor(fondo);
        cell.setHorizontalAlignment(alineacion);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setPadding(4);
        cell.setBorderColor(COLOR_BORDE);
        table.addCell(cell);
    }

    private void agregarResumenTotales(Document document, ReportePdfData data) throws DocumentException {
        if (data.totalesPorMoneda() == null || data.totalesPorMoneda().isEmpty()) {
            return;
        }

        PdfPTable table = new PdfPTable(2);
        table.setWidthPercentage(40);
        table.setHorizontalAlignment(Element.ALIGN_RIGHT);
        table.setWidths(new float[]{50f, 50f});
        table.setSpacingAfter(10);

        DecimalFormat df = new DecimalFormat("#,##0.00", new DecimalFormatSymbols(Locale.US));

        for (var entry : data.totalesPorMoneda().entrySet()) {
            String moneda = entry.getKey();
            BigDecimal total = entry.getValue();

            PdfPCell cellLabel = new PdfPCell(new Phrase("TOTAL " + moneda + ":", FONT_ETIQUETA));
            cellLabel.setBorderColor(COLOR_BORDE);
            cellLabel.setBackgroundColor(COLOR_FILA_PAR);
            cellLabel.setPadding(4);
            table.addCell(cellLabel);

            PdfPCell cellVal = new PdfPCell(new Phrase((moneda.equals("USD") ? "$ " : "S/ ") + df.format(total), FONT_TABLA_MONTO));
            cellVal.setBorderColor(COLOR_BORDE);
            cellVal.setBackgroundColor(COLOR_FILA_PAR);
            cellVal.setHorizontalAlignment(Element.ALIGN_RIGHT);
            cellVal.setPadding(4);
            table.addCell(cellVal);
        }

        document.add(table);
    }

    private void agregarAvisoIntegridadYLegal(Document document, String manifestHash) throws DocumentException {
        PdfPTable table = new PdfPTable(1);
        table.setWidthPercentage(100);
        table.setSpacingBefore(12);

        Phrase p = new Phrase();
        p.add(new Phrase("INTEGRIDAD TÉCNICA DEL MANIFIESTO DE DATOS (SHA-256):\n", FONT_ETIQUETA));
        p.add(new Phrase(manifestHash + "\n\n", FontFactory.getFont(FontFactory.COURIER, 7, Color.BLACK)));
        p.add(new Phrase("AVISO OBLIGATORIO: Este documento es un REPORTE INFORMATIVO emitido exclusivamente para consulta del beneficiario a través del sistema web. NO constituye constancia judicial oficial, NO cuenta con firma digital en los términos de la Ley N° 27269, y NO autoriza el cobro, endoso ni disposición de los fondos judiciales consignados. El hash SHA-256 definitivo de los bytes del PDF es entregado en la cabecera HTTP X-Report-SHA256 y registrado en los libros de auditoría del sistema.", FONT_AVISO_LEGAL));

        PdfPCell cell = new PdfPCell(p);
        cell.setPadding(8);
        cell.setBorderColor(COLOR_BORDE);
        cell.setBackgroundColor(COLOR_FILA_PAR);
        table.addCell(cell);

        document.add(table);
    }

    /**
     * Event Helper para aplicar la marca de agua diagonal y el pie de página numerado en cada página.
     */
    private static class ReportePageEventHelper extends PdfPageEventHelper {

        private final String manifestHash;

        public ReportePageEventHelper(String manifestHash) {
            this.manifestHash = manifestHash;
        }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            try {
                // 1. Marca de agua diagonal en bajo relieve
                PdfContentByte cbUnder = writer.getDirectContentUnder();
                cbUnder.saveState();
                cbUnder.beginText();
                BaseFont bfWatermark = BaseFont.createFont(BaseFont.HELVETICA_BOLD, BaseFont.WINANSI, BaseFont.NOT_EMBEDDED);
                cbUnder.setFontAndSize(bfWatermark, 14);
                cbUnder.setColorFill(COLOR_MARCA_AGUA);

                float x = (document.right() + document.left()) / 2f;
                float y = (document.top() + document.bottom()) / 2f;

                cbUnder.showTextAligned(
                        PdfContentByte.ALIGN_CENTER,
                        "REPORTE INFORMATIVO — SIN VALOR DE CONSTANCIA OFICIAL — NO AUTORIZA COBRO NI ENDOSO",
                        x, y, 45f);
                cbUnder.endText();
                cbUnder.restoreState();

                // 2. Pie de página con numeración y aviso
                PdfContentByte cbOver = writer.getDirectContent();
                cbOver.saveState();
                cbOver.beginText();
                BaseFont bfFooter = BaseFont.createFont(BaseFont.HELVETICA, BaseFont.WINANSI, BaseFont.NOT_EMBEDDED);
                cbOver.setFontAndSize(bfFooter, 7);
                cbOver.setColorFill(Color.GRAY);

                String paginacion = "Página " + writer.getPageNumber() + " | Manifiesto SHA-256: " + manifestHash.substring(0, 16) + "...";
                cbOver.showTextAligned(PdfContentByte.ALIGN_CENTER, paginacion, x, 24, 0);

                cbOver.endText();
                cbOver.restoreState();
            } catch (Exception e) {
                // Ignorar excepción en renderizado de marcas decorativas
            }
        }
    }
}
