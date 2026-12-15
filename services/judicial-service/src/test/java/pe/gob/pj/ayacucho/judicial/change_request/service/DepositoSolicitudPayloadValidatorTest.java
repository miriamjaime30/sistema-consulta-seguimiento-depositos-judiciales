package pe.gob.pj.ayacucho.judicial.change_request.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("DepositoSolicitudPayloadValidator — Pruebas Unitarias")
class DepositoSolicitudPayloadValidatorTest {

    private final DepositoSolicitudPayloadValidator validator =
            new DepositoSolicitudPayloadValidator(new ObjectMapper());

    @Test
    @DisplayName("parseAlta recupera objeto tipado completo incluyendo campos opcionales y normaliza moneda/hash")
    void parseAlta_recuperaCamposTipadosYPreservaOpcionales() {
        UUID proveidoUuid = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        String hashUpper = "A1B2C3D4E5F67890".repeat(4);
        String rawJson = """
            {
              "accion": "ALTA_DEPOSITO",
              "idExpediente": 20,
              "idBeneficiario": 10,
              "numeroDeposito": "  DEP-2026-0042  ",
              "depositante": "Consignante Perú S.A.",
              "monto": 2500.5,
              "fechaEmision": "2026-11-26T10:15:30Z",
              "organoJurisdiccional": "1er Juzgado de Familia",
              "secretario": "Dr. Mendoza",
              "demandante": "Rosa Huamán",
              "demandado": "Consignante Perú S.A.",
              "motivoDeposito": "Pensión alimenticia",
              "proveidoArchivoUuid": "%s",
              "proveidoHashSha256": "%s"
            }
            """.formatted(proveidoUuid, hashUpper);

        DepositoSolicitudPayloadValidator.AltaDepositoData data = validator.parseAlta(rawJson, 20L);

        assertThat(data.idExpediente()).isEqualTo(20L);
        assertThat(data.idBeneficiario()).isEqualTo(10L);
        assertThat(data.numeroDeposito()).isEqualTo("DEP-2026-0042");
        assertThat(data.depositante()).isEqualTo("Consignante Perú S.A.");
        assertThat(data.moneda()).isEqualTo("PEN");
        assertThat(data.monto()).isEqualByComparingTo(new BigDecimal("2500.50"));
        assertThat(data.monto().scale()).isEqualTo(2);
        assertThat(data.fechaEmision()).isEqualTo(Instant.parse("2026-11-26T10:15:30Z"));
        assertThat(data.organoJurisdiccional()).isEqualTo("1er Juzgado de Familia");
        assertThat(data.secretario()).isEqualTo("Dr. Mendoza");
        assertThat(data.demandante()).isEqualTo("Rosa Huamán");
        assertThat(data.demandado()).isEqualTo("Consignante Perú S.A.");
        assertThat(data.motivoDeposito()).isEqualTo("Pensión alimenticia");
        assertThat(data.proveidoArchivoUuid()).isEqualTo(proveidoUuid);
        assertThat(data.proveidoHashSha256()).isEqualTo(hashUpper.toLowerCase());
    }

    @Test
    @DisplayName("parseAlta mantiene proveidoHashSha256 y motivoDeposito opcionales y reutiliza validaciones estrictas")
    void parseAlta_mantieneOpcionalesNullYRechazaConversionesOUnknownFields() {
        String sinOpcionales = """
            {
              "numeroDeposito": "DEP-2026-0043",
              "depositante": "Empresa X",
              "moneda": "USD",
              "monto": 100,
              "fechaEmision": "2026-11-26T12:00:00Z",
              "organoJurisdiccional": "Juzgado Paz",
              "secretario": "Sec. Quispe",
              "demandante": "Ana",
              "demandado": "Empresa X"
            }
            """;

        DepositoSolicitudPayloadValidator.AltaDepositoData data = validator.parseAlta(sinOpcionales, 30L);
        assertThat(data.idBeneficiario()).isNull();
        assertThat(data.moneda()).isEqualTo("USD");
        assertThat(data.monto()).isEqualByComparingTo("100.00");
        assertThat(data.motivoDeposito()).isNull();
        assertThat(data.proveidoArchivoUuid()).isNull();
        assertThat(data.proveidoHashSha256()).isNull();

        String conCampoExtra = sinOpcionales.replace("\"USD\"", "\"USD\", \"campoExtra\": 1");
        assertThatThrownBy(() -> validator.parseAlta(conCampoExtra, 30L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("campoExtra");

        String conMontoString = sinOpcionales.replace("\"monto\": 100", "\"monto\": \"100\"");
        assertThatThrownBy(() -> validator.parseAlta(conMontoString, 30L))
                .isInstanceOf(IllegalArgumentException.class);

        String conIdExpedienteDistinto = sinOpcionales.replace("\"USD\"", "\"USD\", \"idExpediente\": 99");
        assertThatThrownBy(() -> validator.parseAlta(conIdExpedienteDistinto, 30L))
                .isInstanceOf(IllegalArgumentException.class);

        // TASK-UX-03C: parseAlta (aprobación de solicitudes ya registradas) sigue aceptando USD; la captura de nuevas
        // altas solo admite PEN.
        assertThatThrownBy(() -> validator.validateAndNormalize(TipoCambio.ALTA_DEPOSITO, sinOpcionales, 30L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PEN");
        var normalized = validator.validateAndNormalize(
                TipoCambio.ALTA_DEPOSITO, sinOpcionales.replace("\"USD\"", "\"PEN\""), 30L);
        assertThat(normalized.numeroDeposito()).isEqualTo("DEP-2026-0043");
    }

    @Test
    @DisplayName("MODIFICACION_DEPOSITO: semántica tri-estado (omitido vs null/vacío vs valor) sobrevive serialización y re-parseo")
    void modificacion_triEstadoOpcionales_sobreviveCanonicalJsonYParseo() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        UUID proveidoUuid = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
        String hashUpper = "B1C2D3E4F5A67890".repeat(4);

        // 1. Opcional omitido -> clave AUSENTE en canonicalJson y OptionalField.Omitted al re-parsear
        String conOmitidos = """
            {
              "organoJurisdiccional": "2do Juzgado de Familia",
              "secretario": "Sec. Ramos",
              "demandante": "Rosa Huamán",
              "demandado": "Empresa X",
              "numeroDepositoVerificado": "DEP-2026-0100",
              "motivoCambio": "Actualización administrativa sin tocar proveído"
            }
            """;
        var resOmitidos = validator.validateAndNormalize(TipoCambio.MODIFICACION_DEPOSITO, conOmitidos, null);
        JsonNode jsonOmitidos = mapper.readTree(resOmitidos.canonicalJson());
        assertThat(jsonOmitidos.has("motivoDeposito")).isFalse();
        assertThat(jsonOmitidos.has("proveidoArchivoUuid")).isFalse();
        assertThat(jsonOmitidos.has("proveidoHashSha256")).isFalse();

        var parsedOmitidos = validator.parseModificacion(resOmitidos.canonicalJson());
        assertThat(parsedOmitidos.motivoDeposito().isPresent()).isFalse();
        assertThat(parsedOmitidos.proveidoArchivoUuid().isPresent()).isFalse();
        assertThat(parsedOmitidos.proveidoHashSha256().isPresent()).isFalse();
        assertThat(parsedOmitidos.motivoDeposito().resolveAgainst("Motivo anterior")).isEqualTo("Motivo anterior");
        assertThat(parsedOmitidos.proveidoArchivoUuid().resolveAgainst(proveidoUuid)).isEqualTo(proveidoUuid);
        assertThat(parsedOmitidos.proveidoHashSha256().resolveAgainst("c".repeat(64))).isEqualTo("c".repeat(64));

        // 2. Opcional explícitamente null o "" / "   " -> clave PRESENTE con JSON null y borra a NULL al aprobar
        String conNullYVacios = """
            {
              "organoJurisdiccional": "2do Juzgado de Familia",
              "secretario": "Sec. Ramos",
              "demandante": "Rosa Huamán",
              "demandado": "Empresa X",
              "motivoDeposito": null,
              "proveidoArchivoUuid": "   ",
              "proveidoHashSha256": "",
              "numeroDepositoVerificado": "DEP-2026-0100",
              "motivoCambio": "Limpieza explícita de metadatos documentales"
            }
            """;
        var resNulos = validator.validateAndNormalize(TipoCambio.MODIFICACION_DEPOSITO, conNullYVacios, null);
        JsonNode jsonNulos = mapper.readTree(resNulos.canonicalJson());
        assertThat(jsonNulos.has("motivoDeposito")).isTrue();
        assertThat(jsonNulos.get("motivoDeposito").isNull()).isTrue();
        assertThat(jsonNulos.has("proveidoArchivoUuid")).isTrue();
        assertThat(jsonNulos.get("proveidoArchivoUuid").isNull()).isTrue();
        assertThat(jsonNulos.has("proveidoHashSha256")).isTrue();
        assertThat(jsonNulos.get("proveidoHashSha256").isNull()).isTrue();

        var parsedNulos = validator.parseModificacion(resNulos.canonicalJson());
        assertThat(parsedNulos.motivoDeposito().isPresent()).isTrue();
        assertThat(parsedNulos.proveidoArchivoUuid().isPresent()).isTrue();
        assertThat(parsedNulos.proveidoHashSha256().isPresent()).isTrue();
        assertThat(parsedNulos.motivoDeposito().resolveAgainst("Motivo anterior")).isNull();
        assertThat(parsedNulos.proveidoArchivoUuid().resolveAgainst(proveidoUuid)).isNull();
        assertThat(parsedNulos.proveidoHashSha256().resolveAgainst("c".repeat(64))).isNull();

        // 3. Opcional con valor válido -> clave presente con valor normalizado
        String conValores = """
            {
              "organoJurisdiccional": "  2do Juzgado de Familia  ",
              "secretario": "Sec. Ramos",
              "demandante": "Rosa Huamán",
              "demandado": "Empresa X",
              "motivoDeposito": "  Resolución aclaratoria  ",
              "proveidoArchivoUuid": " %s ",
              "proveidoHashSha256": " %s ",
              "numeroDepositoVerificado": "DEP-2026-0100",
              "motivoCambio": "Carga de nuevo proveído"
            }
            """.formatted(proveidoUuid, hashUpper);
        var resValores = validator.validateAndNormalize(TipoCambio.MODIFICACION_DEPOSITO, conValores, null);
        var parsedValores = validator.parseModificacion(resValores.canonicalJson());
        assertThat(parsedValores.organoJurisdiccional()).isEqualTo("2do Juzgado de Familia");
        assertThat(parsedValores.motivoDeposito().resolveAgainst("previo")).isEqualTo("Resolución aclaratoria");
        assertThat(parsedValores.proveidoArchivoUuid().resolveAgainst(null)).isEqualTo(proveidoUuid);
        assertThat(parsedValores.proveidoHashSha256().resolveAgainst(null)).isEqualTo(hashUpper.toLowerCase());
    }

    @Test
    @DisplayName("MODIFICACION_DEPOSITO: rechaza todos los campos inmutables, financieros y tipos/formatos inválidos")
    void modificacion_rechazaCamposInmutablesYTtiposInvalidos() {
        String base = """
            {
              "organoJurisdiccional": "1er Juzgado",
              "secretario": "Sec. Paz",
              "demandante": "Ana",
              "demandado": "Luis",
              "numeroDepositoVerificado": "DEP-2026-0100",
              "motivoCambio": "Rectificación administrativa"
            }
            """;

        List<String> camposProhibidos = List.of(
            "\"numeroDeposito\": \"DEP-001\"",
            "\"monto\": 1500.00",
            "\"moneda\": \"PEN\"",
            "\"fechaEmision\": \"2026-11-26T10:00:00Z\"",
            "\"depositante\": \"Empresa X\"",
            "\"idBeneficiario\": 10",
            "\"idExpediente\": 20",
            "\"estadoDeposito\": \"DISPONIBLE_COBRO\"",
            "\"esVigente\": true",
            "\"idVersion\": 1",
            "\"idDeposito\": 100",
            "\"campoDesconocido\": \"x\"",
            "\"monto\": null"
        );

        for (String extra : camposProhibidos) {
            String payload = base.replace("\"motivoCambio\":", extra + ",\n  \"motivoCambio\":");
            assertThatThrownBy(() -> validator.validateAndNormalize(TipoCambio.MODIFICACION_DEPOSITO, payload, null))
                .as("Debe rechazar campo inmutable/prohibido: %s", extra)
                .isInstanceOf(IllegalArgumentException.class);
        }

        // Tipos o formatos inválidos en opcionales y obligatorios
        for (String campoInvalido : List.of(
            base.replace("\"motivoCambio\":", "\"motivoDeposito\": 123,\n  \"motivoCambio\":"),
            base.replace("\"motivoCambio\":", "\"proveidoArchivoUuid\": \"no-uuid\",\n  \"motivoCambio\":"),
            base.replace("\"motivoCambio\":", "\"proveidoArchivoUuid\": true,\n  \"motivoCambio\":"),
            base.replace("\"motivoCambio\":", "\"proveidoHashSha256\": \"abcd\",\n  \"motivoCambio\":"),
            base.replace("\"motivoCambio\":", "\"proveidoHashSha256\": 999,\n  \"motivoCambio\":"),
            base.replace("\"Rectificación administrativa\"", "null"),
            base.replace("\"Rectificación administrativa\"", "\"\"")
        )) {
            assertThatThrownBy(() -> validator.validateAndNormalize(TipoCambio.MODIFICACION_DEPOSITO, campoInvalido, null))
                .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
