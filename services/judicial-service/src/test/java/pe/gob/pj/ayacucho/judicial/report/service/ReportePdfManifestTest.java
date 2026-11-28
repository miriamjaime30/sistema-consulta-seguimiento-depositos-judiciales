package pe.gob.pj.ayacucho.judicial.report.service;

import org.junit.jupiter.api.Test;
import pe.gob.pj.ayacucho.judicial.report.dto.ReporteDepositoItem;
import pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfData;
import pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfManifest;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ReportePdfManifestTest {

    @Test
    void canonicalBytesAreDeterministicRegardlessOfMapIterationOrder() {
        Map<String, BigDecimal> first = new HashMap<>();
        first.put("USD", new BigDecimal("12.50"));
        first.put("PEN", new BigDecimal("20.00"));
        Map<String, BigDecimal> second = new HashMap<>();
        second.put("PEN", new BigDecimal("20.00"));
        second.put("USD", new BigDecimal("12.50"));

        assertThat(ReportePdfManifest.from(data(first)).canonicalBytes())
                .isEqualTo(ReportePdfManifest.from(data(second)).canonicalBytes());
    }

    @Test
    void canonicalRowsHaveTotalNullsFirstOrderAcrossPermutationsAndPreserveDuplicates() {
        ReportePdfManifest.Fila rowB = new ReportePdfManifest.Fila("DEP-B", "EXP-2", "Juzgado B",
                "27/11/2026", "PEN", "20.00");
        ReportePdfManifest.Fila rowA = new ReportePdfManifest.Fila("DEP-A", "EXP-1", "Juzgado A",
                "26/11/2026", "PEN", "10.00");
        ReportePdfManifest.Fila rowNull = new ReportePdfManifest.Fila(null, "EXP-0", null,
                null, null, null);
        List<ReportePdfManifest.Fila> firstOrder = List.of(rowB, rowA, rowB, rowNull);
        List<ReportePdfManifest.Fila> secondOrder = List.of(rowNull, rowB, rowB, rowA);
        ReportePdfManifest first = manifest(firstOrder);
        ReportePdfManifest second = manifest(secondOrder);

        assertThat(first.filas()).containsExactly(rowNull, rowA, rowB, rowB);
        assertThat(second.filas()).containsExactlyElementsOf(first.filas());
        assertThat(first.canonicalBytes()).isEqualTo(second.canonicalBytes());
        assertThat(first.sha256()).isEqualTo(second.sha256());
    }

    @Test
    void nullAndEmptyAndSpecialCharactersHaveUnambiguousEncodings() {
        ReportePdfManifest nullText = ReportePdfManifest.from(new ReportePdfData(
                null, "DNI", "1", "Ámbito|;[]\\", null, Instant.EPOCH, List.of(), Map.of()));
        ReportePdfManifest emptyText = ReportePdfManifest.from(new ReportePdfData(
                "", "DNI", "1", "Ámbito|;[]\\", null, Instant.EPOCH, List.of(), Map.of()));

        assertThat(nullText.canonicalBytes()).isNotEqualTo(emptyText.canonicalBytes());
        assertThat(nullText.canonicalBytes()).contains((byte) 0xC3, (byte) 0x81);
        assertThat(ReportePdfManifest.from(data(Map.of())).canonicalBytes())
                .isNotEqualTo(ReportePdfManifest.from(new ReportePdfData(
                        "Beneficiario|[x]", "DNI", "1", "Todos", null, Instant.EPOCH, List.of(), Map.of()))
                        .canonicalBytes());
    }

    @Test
    void everyRenderedVariableFieldChangesTheManifestDigest() {
        ReportePdfManifest base = ReportePdfManifest.from(data(Map.of("PEN", new BigDecimal("10.00"))));
        assertThat(with(base, "otro nombre", base.tipoDocumento(), base.numeroDocumento(), base.ambito(),
                base.fechaEmision(), base.filas(), base.totales()).sha256()).isNotEqualTo(base.sha256());
        assertThat(with(base, base.beneficiarioNombre(), "CE", base.numeroDocumento(), base.ambito(),
                base.fechaEmision(), base.filas(), base.totales()).sha256()).isNotEqualTo(base.sha256());
        assertThat(with(base, base.beneficiarioNombre(), base.tipoDocumento(), "2", base.ambito(),
                base.fechaEmision(), base.filas(), base.totales()).sha256()).isNotEqualTo(base.sha256());
        assertThat(with(base, base.beneficiarioNombre(), base.tipoDocumento(), base.numeroDocumento(), "Otro ámbito",
                base.fechaEmision(), base.filas(), base.totales()).sha256()).isNotEqualTo(base.sha256());
        assertThat(with(base, base.beneficiarioNombre(), base.tipoDocumento(), base.numeroDocumento(), base.ambito(),
                "27/11/2026 00:00:00 -05:00", base.filas(), base.totales()).sha256()).isNotEqualTo(base.sha256());

        ReportePdfManifest.Fila row = base.filas().get(0);
        for (int field = 0; field < 6; field++) {
            List<ReportePdfManifest.Fila> changed = List.of(new ReportePdfManifest.Fila(
                    field == 0 ? "999" : row.numeroDeposito(),
                    field == 1 ? "EXP-2" : row.numeroExpediente(),
                    field == 2 ? "OTRO ÓRGANO" : row.organoJurisdiccional(),
                    field == 3 ? "28/11/2026" : row.fechaDeposito(),
                    field == 4 ? "USD" : row.moneda(),
                    field == 5 ? "10.01" : row.monto()));
            assertThat(with(base, base.beneficiarioNombre(), base.tipoDocumento(), base.numeroDocumento(), base.ambito(),
                    base.fechaEmision(), changed, base.totales()).sha256()).isNotEqualTo(base.sha256());
        }
        assertThat(with(base, base.beneficiarioNombre(), base.tipoDocumento(), base.numeroDocumento(), base.ambito(),
                base.fechaEmision(), base.filas(), List.of(new ReportePdfManifest.Total("PEN", "11.00")))
                .sha256()).isNotEqualTo(base.sha256());
    }

    @Test
    void monetaryTextPreservesMoreThanTwoFractionalDigits() {
        assertThat(ReportePdfManifest.formatAmount(new BigDecimal("1234.0050"))).isEqualTo("1,234.0050");
        assertThat(ReportePdfManifest.formatAmount(new BigDecimal("7.5"))).isEqualTo("7.50");
        assertThat(ReportePdfManifest.formatAmount(null)).isNull();
    }

    private static ReportePdfData data(Map<String, BigDecimal> totals) {
        return new ReportePdfData("Beneficiario", "DNI", "123", "Todos", null,
                Instant.parse("2026-11-27T15:00:00Z"),
                List.of(new ReporteDepositoItem(1L, "DEP|1", new BigDecimal("10.00"), "PEN", "Banco",
                        Instant.parse("2026-11-26T00:00:00Z"), "EXP-1", "Juzgado", "Secretaría", 4L, "ACTIVO")),
                totals);
    }

    private static ReportePdfManifest manifest(List<ReportePdfManifest.Fila> rows) {
        return new ReportePdfManifest("Beneficiario", "DNI", "123", "Todos",
                "27/11/2026 10:00:00 -05:00", rows, List.of(),
                ReportePdfManifest.MENSAJE_SIN_DEPOSITOS, ReportePdfManifest.AVISO_LEGAL,
                ReportePdfManifest.MARCA_AGUA);
    }

    private static ReportePdfManifest with(ReportePdfManifest original, String name, String type, String number,
                                           String scope, String issueDate, List<ReportePdfManifest.Fila> rows,
                                           List<ReportePdfManifest.Total> totals) {
        return new ReportePdfManifest(name, type, number, scope, issueDate, rows, totals,
                original.mensajeSinDepositos(), original.avisoLegal(), original.marcaAgua());
    }
}
