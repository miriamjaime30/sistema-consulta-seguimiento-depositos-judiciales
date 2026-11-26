package pe.gob.pj.ayacucho.judicial.change_request.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;

import java.math.BigDecimal;
import java.time.Instant;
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

        var normalized = validator.validateAndNormalize(TipoCambio.ALTA_DEPOSITO, sinOpcionales, 30L);
        assertThat(normalized.numeroDeposito()).isEqualTo("DEP-2026-0043");
    }
}
