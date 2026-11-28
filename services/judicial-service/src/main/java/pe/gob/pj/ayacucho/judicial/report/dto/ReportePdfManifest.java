package pe.gob.pj.ayacucho.judicial.report.dto;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Immutable, versioned source for both PDF rendering and the manifest digest. */
public record ReportePdfManifest(
        String beneficiarioNombre,
        String tipoDocumento,
        String numeroDocumento,
        String ambito,
        String fechaEmision,
        List<Fila> filas,
        List<Total> totales,
        String mensajeSinDepositos,
        String avisoLegal,
        String marcaAgua
) {
    public static final String MARCA_AGUA =
            "REPORTE INFORMATIVO  SIN VALOR DE CONSTANCIA OFICIAL  NO AUTORIZA COBRO NI ENDOSO";
    public static final String AVISO_LEGAL = "Este documento es un reporte informativo. "
            + "Su hash SHA-256 permite verificar técnicamente la integridad de los bytes o del manifiesto "
            + "según se indique; no es firma digital, certificado de autenticidad ni constancia judicial oficial. "
            + "No autoriza el cobro, endoso ni disposición de fondos judiciales.";
    public static final String MENSAJE_SIN_DEPOSITOS =
            "A la fecha de emisión de este reporte, no se registran depósitos judiciales autorizados y publicados "
                    + "para el beneficiario en el ámbito consultado.";

    private static final ZoneId ZONA_PERU = ZoneId.of("America/Lima");
    private static final DateTimeFormatter FECHA_HORA = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss XXX");
    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private static final Comparator<String> TEXTO_NULOS_PRIMERO = Comparator.nullsFirst(String::compareTo);
    /** Visible row order follows the exact field order serialized below; duplicate rows remain duplicated. */
    private static final Comparator<Fila> ORDEN_FILAS = Comparator
            .comparing(Fila::numeroDeposito, TEXTO_NULOS_PRIMERO)
            .thenComparing(Fila::numeroExpediente, TEXTO_NULOS_PRIMERO)
            .thenComparing(Fila::organoJurisdiccional, TEXTO_NULOS_PRIMERO)
            .thenComparing(Fila::fechaDeposito, TEXTO_NULOS_PRIMERO)
            .thenComparing(Fila::moneda, TEXTO_NULOS_PRIMERO)
            .thenComparing(Fila::monto, TEXTO_NULOS_PRIMERO);

    public ReportePdfManifest {
        filas = filas == null ? List.of() : filas.stream().sorted(ORDEN_FILAS).toList();
        totales = totales == null ? List.of() : totales.stream()
                .sorted(Comparator.comparing(Total::moneda, Comparator.nullsFirst(String::compareTo)))
                .toList();
    }

    public static ReportePdfManifest from(ReportePdfData data) {
        List<Fila> filas = data.items() == null ? List.of() : data.items().stream()
                .map(item -> {
                    validateAmountScale(item.monto());
                    return new Fila(
                        item.numeroDeposito(), item.numeroExpediente(), item.organoJurisdiccional(),
                        item.fechaEmision() == null ? null : FECHA.format(item.fechaEmision().atZone(ZONA_PERU)),
                        item.moneda(), formatAmount(item.monto()));
                })
                .toList();

        List<Total> totales = new ArrayList<>();
        if (data.totalesPorMoneda() != null) {
            for (Map.Entry<String, BigDecimal> entry : data.totalesPorMoneda().entrySet()) {
                validateAmountScale(entry.getValue());
                totales.add(new Total(entry.getKey(), formatAmount(entry.getValue())));
            }
        }

        return new ReportePdfManifest(
                data.beneficiarioNombreCompleto(), data.beneficiarioTipoDocumento(),
                data.beneficiarioNumeroDocumento(), data.ambitoConsulta(),
                data.fechaEmision() == null ? null : FECHA_HORA.format(data.fechaEmision().atZone(ZONA_PERU)),
                filas, totales, MENSAJE_SIN_DEPOSITOS, AVISO_LEGAL, MARCA_AGUA);
    }

    /** Canonical binary encoding: fixed field order, UTF-8, null marker, byte length, and framed lists. */
    public byte[] canonicalBytes() {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            writeString(out, "SCS-REPORT-MANIFEST-v1");
            writeString(out, beneficiarioNombre);
            writeString(out, tipoDocumento);
            writeString(out, numeroDocumento);
            writeString(out, ambito);
            writeString(out, fechaEmision);
            out.writeInt(filas.size());
            for (Fila fila : filas) {
                writeString(out, fila.numeroDeposito());
                writeString(out, fila.numeroExpediente());
                writeString(out, fila.organoJurisdiccional());
                writeString(out, fila.fechaDeposito());
                writeString(out, fila.moneda());
                writeString(out, fila.monto());
            }
            out.writeInt(totales.size());
            for (Total total : totales) {
                writeString(out, total.moneda());
                writeString(out, total.monto());
            }
            writeString(out, mensajeSinDepositos);
            writeString(out, avisoLegal);
            writeString(out, marcaAgua);
            out.flush();
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException("No se pudo serializar el manifiesto PDF", impossible);
        }
    }

    public String sha256() {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonicalBytes()));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 no está disponible", impossible);
        }
    }

    /** Locale independent grouping while preserving every original fractional digit. */
    public static String formatAmount(BigDecimal amount) {
        if (amount == null) return null;
        String plain = amount.toPlainString();
        boolean negative = plain.startsWith("-");
        String unsigned = negative ? plain.substring(1) : plain;
        int decimal = unsigned.indexOf('.');
        String integer = decimal < 0 ? unsigned : unsigned.substring(0, decimal);
        String fraction = decimal < 0 ? "" : unsigned.substring(decimal + 1);
        StringBuilder grouped = new StringBuilder();
        for (int i = 0; i < integer.length(); i++) {
            if (i > 0 && (integer.length() - i) % 3 == 0) grouped.append(',');
            grouped.append(integer.charAt(i));
        }
        while (fraction.length() < 2) fraction += "0";
        return (negative ? "-" : "") + grouped + "." + fraction;
    }

    private static void validateAmountScale(BigDecimal amount) {
        if (amount != null && amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalStateException("El importe excede la escala monetaria NUMERIC(12,2) permitida");
        }
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        if (value == null) {
            out.writeInt(-1);
            return;
        }
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(encoded.length);
        out.write(encoded);
    }

    public record Fila(String numeroDeposito, String numeroExpediente, String organoJurisdiccional,
                       String fechaDeposito, String moneda, String monto) { }
    public record Total(String moneda, String monto) { }
}
