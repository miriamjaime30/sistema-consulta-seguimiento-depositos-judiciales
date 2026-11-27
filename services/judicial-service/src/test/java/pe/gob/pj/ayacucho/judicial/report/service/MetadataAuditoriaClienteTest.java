package pe.gob.pj.ayacucho.judicial.report.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MetadataAuditoriaClienteTest {

    @Test
    void ipSeEnmascaraYNoUsaValoresInvalidos() {
        assertThat(MetadataAuditoriaCliente.ipEnmascarada("192.168.10.27")).isEqualTo("192.168.10.0/24");
        assertThat(MetadataAuditoriaCliente.ipEnmascarada("2001:db8:abcd:1234::1")).endsWith("/48").contains("2001:db8:abcd");
        assertThat(MetadataAuditoriaCliente.ipEnmascarada("192.168.999.1")).isNull();
        assertThat(MetadataAuditoriaCliente.ipEnmascarada("host.example")).isNull();
        assertThat(MetadataAuditoriaCliente.ipEnmascarada(null)).isNull();
    }

    @Test
    void userAgentSeReduceAFamiliaYVersionMayor() {
        assertThat(MetadataAuditoriaCliente.userAgentReducido(
                "Mozilla/5.0 Chrome/130.0.0.0 Safari/537.36")).isEqualTo("Chrome/130");
        assertThat(MetadataAuditoriaCliente.userAgentReducido("private-device-id/secret")).isEqualTo("Otro");
        assertThat(MetadataAuditoriaCliente.userAgentReducido("Chrome/130\nforged")).isNull();
        assertThat(MetadataAuditoriaCliente.userAgentReducido("x".repeat(513))).isNull();
        assertThat(MetadataAuditoriaCliente.userAgentReducido(null)).isNull();
    }
}
