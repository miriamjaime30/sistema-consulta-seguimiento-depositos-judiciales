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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfManifest;
import pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfData;

import java.awt.Color;
import java.io.ByteArrayOutputStream;

/**
 * Componente stateless encargado del renderizado en memoria de reportes informativos en formato PDF
 * mediante OpenPDF.
 */
@Component
public class PdfReportGenerator {

    private final WatermarkPainter watermarkPainter;
    private final int maxPdfBytes;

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

    public PdfReportGenerator() {
        this(PdfReportGenerator::paintWatermark, 10 * 1024 * 1024);
    }

    PdfReportGenerator(WatermarkPainter watermarkPainter) {
        this(watermarkPainter, 10 * 1024 * 1024);
    }

    @Autowired
    public PdfReportGenerator(@Value("${app.reportes.pdf.max-bytes:10485760}") int maxPdfBytes) {
        this(PdfReportGenerator::paintWatermark, maxPdfBytes);
    }

    PdfReportGenerator(WatermarkPainter watermarkPainter, int maxPdfBytes) {
        this.watermarkPainter = watermarkPainter;
        this.maxPdfBytes = maxPdfBytes;
    }

    public byte[] generarPdf(ReportePdfData data) {
        ReportePdfManifest manifest = ReportePdfManifest.from(data);
        Document document = new Document(PageSize.A4, 36, 36, 48, 48);
        LimitedPdfOutputStream out = new LimitedPdfOutputStream(maxPdfBytes);
        RenderState renderState = new RenderState();

        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            String manifestHash = manifest.sha256();
            writer.setPageEvent(new ReportePageEventHelper(manifestHash, renderState, watermarkPainter));

            document.open();

            // 1. Encabezado Institucional
            agregarEncabezado(document);

            // 2. Ficha de Datos del Beneficiario y Ámbito
            agregarFichaBeneficiario(document, manifest);

            // 3. Tabla de Depósitos Judiciales
            agregarTablaDepositos(document, manifest);

            // 4. Resumen de Totales por Moneda
            agregarResumenTotales(document, manifest);

            // 5. Manifiesto Criptográfico y Aviso Legal
            agregarAvisoIntegridadYLegal(document, manifest, manifestHash);

            document.close();
            renderState.assertComplete();
            return out.toByteArray();
        } catch (Exception e) {
            if (document.isOpen()) {
                try {
                    document.close();
                } catch (Exception closeFailure) {
                    e.addSuppressed(closeFailure);
                }
            }
            ReporteLimiteExcedidoException limit = findLimitException(e);
            if (limit != null) throw limit;
            throw new IllegalStateException("No se pudo completar de forma segura el reporte PDF", e);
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

    private void agregarFichaBeneficiario(Document document, ReportePdfManifest manifest) throws DocumentException {
        PdfPTable table = new PdfPTable(2);
        table.setWidthPercentage(100);
        table.setWidths(new float[]{50f, 50f});
        table.setSpacingAfter(10);

        table.addCell(crearCeldaDato("BENEFICIARIO:", manifest.beneficiarioNombre()));
        table.addCell(crearCeldaDato("DOCUMENTO:", display(manifest.tipoDocumento()) + " " + display(manifest.numeroDocumento())));
        table.addCell(crearCeldaDato("ÁMBITO:", manifest.ambito()));
        table.addCell(crearCeldaDato("EMISIÓN:", manifest.fechaEmision()));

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

    private void agregarTablaDepositos(Document document, ReportePdfManifest manifest) throws DocumentException {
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

        if (manifest.filas().isEmpty()) {
            PdfPCell cellEmpty = new PdfPCell(new Phrase(
                    manifest.mensajeSinDepositos(),
                    FONT_TABLA_BODY));
            cellEmpty.setColspan(6);
            cellEmpty.setPadding(10);
            cellEmpty.setHorizontalAlignment(Element.ALIGN_CENTER);
            cellEmpty.setBorderColor(COLOR_BORDE);
            table.addCell(cellEmpty);
        } else {
            int rowIndex = 0;
            for (ReportePdfManifest.Fila item : manifest.filas()) {
                Color bg = (rowIndex % 2 == 0) ? COLOR_FILA_IMPAR : COLOR_FILA_PAR;

                agregarCeldaFila(table, item.numeroDeposito(), bg, Element.ALIGN_CENTER, FONT_TABLA_BODY);
                agregarCeldaFila(table, item.numeroExpediente(), bg, Element.ALIGN_LEFT, FONT_TABLA_BODY);
                agregarCeldaFila(table, item.organoJurisdiccional(), bg, Element.ALIGN_LEFT, FONT_TABLA_BODY);
                agregarCeldaFila(table, item.fechaDeposito(), bg, Element.ALIGN_CENTER, FONT_TABLA_BODY);
                agregarCeldaFila(table, item.moneda(), bg, Element.ALIGN_CENTER, FONT_TABLA_BODY);
                agregarCeldaFila(table, item.monto(), bg, Element.ALIGN_RIGHT, FONT_TABLA_MONTO);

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

    private void agregarResumenTotales(Document document, ReportePdfManifest manifest) throws DocumentException {
        if (manifest.totales().isEmpty()) {
            return;
        }

        PdfPTable table = new PdfPTable(2);
        table.setWidthPercentage(40);
        table.setHorizontalAlignment(Element.ALIGN_RIGHT);
        table.setWidths(new float[]{50f, 50f});
        table.setSpacingAfter(10);

        for (ReportePdfManifest.Total total : manifest.totales()) {
            String moneda = total.moneda();

            PdfPCell cellLabel = new PdfPCell(new Phrase("TOTAL " + moneda + ":", FONT_ETIQUETA));
            cellLabel.setBorderColor(COLOR_BORDE);
            cellLabel.setBackgroundColor(COLOR_FILA_PAR);
            cellLabel.setPadding(4);
            table.addCell(cellLabel);

            PdfPCell cellVal = new PdfPCell(new Phrase(display(moneda) + " " + display(total.monto()), FONT_TABLA_MONTO));
            cellVal.setBorderColor(COLOR_BORDE);
            cellVal.setBackgroundColor(COLOR_FILA_PAR);
            cellVal.setHorizontalAlignment(Element.ALIGN_RIGHT);
            cellVal.setPadding(4);
            table.addCell(cellVal);
        }

        document.add(table);
    }

    private void agregarAvisoIntegridadYLegal(Document document, ReportePdfManifest manifest,
                                               String manifestHash) throws DocumentException {
        PdfPTable table = new PdfPTable(1);
        table.setWidthPercentage(100);
        table.setSpacingBefore(12);

        Phrase p = new Phrase();
        p.add(new Phrase("INTEGRIDAD TÉCNICA DEL MANIFIESTO DE DATOS (SHA-256):\n", FONT_ETIQUETA));
        p.add(new Phrase(manifestHash + "\n\n", FontFactory.getFont(FontFactory.COURIER, 7, Color.BLACK)));
        p.add(new Phrase(manifest.avisoLegal(), FONT_AVISO_LEGAL));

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
        private final RenderState state;
        private final WatermarkPainter painter;

        ReportePageEventHelper(String manifestHash, RenderState state, WatermarkPainter painter) {
            this.manifestHash = manifestHash;
            this.state = state;
            this.painter = painter;
        }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            state.pages++;
            try {
                // 1. Marca de agua diagonal en bajo relieve
                PdfContentByte cbUnder = writer.getDirectContentUnder();
                cbUnder.saveState();
                cbUnder.beginText();
                BaseFont bfWatermark = BaseFont.createFont(BaseFont.HELVETICA_BOLD, BaseFont.WINANSI, BaseFont.NOT_EMBEDDED);
                float x = (document.right() + document.left()) / 2f;
                float y = (document.top() + document.bottom()) / 2f;
                painter.paint(cbUnder, bfWatermark, x, y, ReportePdfManifest.MARCA_AGUA);
                cbUnder.endText();
                cbUnder.restoreState();
                state.watermarkedPages++;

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
                state.failure = e;
                throw new IllegalStateException("No se pudo aplicar la marca de agua al PDF", e);
            }
        }
    }

    private static void paintWatermark(PdfContentByte canvas, BaseFont font, float x, float y, String text) {
        canvas.setFontAndSize(font, 14);
        canvas.setColorFill(COLOR_MARCA_AGUA);
        canvas.showTextAligned(PdfContentByte.ALIGN_CENTER, text, x, y, 45f);
    }

    private static String display(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    private static ReporteLimiteExcedidoException findLimitException(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof ReporteLimiteExcedidoException limit) return limit;
        }
        return null;
    }

    @FunctionalInterface
    interface WatermarkPainter {
        void paint(PdfContentByte canvas, BaseFont font, float x, float y, String text);
    }

    private static final class RenderState {
        private int pages;
        private int watermarkedPages;
        private Exception failure;

        private void assertComplete() {
            if (failure != null || pages == 0 || watermarkedPages != pages) {
                throw new IllegalStateException("El PDF no contiene una marca de agua confirmada en cada página", failure);
            }
        }
    }

    private static final class LimitedPdfOutputStream extends java.io.OutputStream {
        private final int maximum;
        private final ByteArrayOutputStream delegate = new ByteArrayOutputStream();

        private LimitedPdfOutputStream(int maximum) {
            this.maximum = maximum;
        }

        @Override
        public void write(int value) {
            ensureCapacityFor(1);
            delegate.write(value);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) {
            if (bytes == null) throw new NullPointerException("bytes");
            if (offset < 0 || length < 0 || length > bytes.length - offset) throw new IndexOutOfBoundsException();
            ensureCapacityFor(length);
            delegate.write(bytes, offset, length);
        }

        private void ensureCapacityFor(int length) {
            if (length > maximum - delegate.size()) throw new ReporteLimiteExcedidoException();
        }

        private byte[] toByteArray() {
            return delegate.toByteArray();
        }
    }
}
