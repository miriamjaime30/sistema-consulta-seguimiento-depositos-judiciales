package pe.gob.pj.ayacucho.judicial.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.BeneficiarioBusquedaResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.BeneficiarioService;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.dto.DepositoResponse;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.deposit.service.DepositoService;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.DepositoNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TASK-88A — Pruebas Unitarias de Búsqueda por Identificador de Negocio")
class BusquedasNegocioServiceTest {

    @Mock
    private DepositoJudicialRepository depositoRepository;
    @Mock
    private DepositoVersionRepository versionRepository;
    @Mock
    private HistorialDepositoRepository historialRepository;
    @Mock
    private ExpedienteRepository expedienteRepository;
    @Mock
    private BeneficiarioRepository beneficiarioRepository;
    @Mock
    private BeneficiarioExpedienteRepository asociacionRepository;
    @Mock
    private AuditoriaJudicialService auditoria;
    @Mock
    private OutboxService outboxService;

    @InjectMocks
    private DepositoService depositoService;

    @InjectMocks
    private BeneficiarioService beneficiarioService;

    @Test
    @DisplayName("DepositoService.buscarPorNumero retorna DepositoResponse y normaliza espacios")
    void buscarDepositoPorNumeroExitoso() {
        Expediente exp = Expediente.builder()
                .idExpediente(10L)
                .numeroExpediente("EXP-2026-0010")
                .build();
        DepositoJudicial dep = DepositoJudicial.builder()
                .idDeposito(25L)
                .expediente(exp)
                .numeroDeposito("DEP-2026-0025")
                .depositante("BANCO DE LA NACION")
                .moneda("PEN")
                .monto(new BigDecimal("500.00"))
                .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
                .fechaEmision(Instant.parse("2026-12-01T10:00:00Z"))
                .build();

        when(depositoRepository.findByNumeroDeposito("DEP-2026-0025")).thenReturn(Optional.of(dep));

        DepositoResponse response = depositoService.buscarPorNumero("  DEP-2026-0025  ");
        assertThat(response.idDeposito()).isEqualTo(25L);
        assertThat(response.idExpediente()).isEqualTo(10L);
        assertThat(response.numeroDeposito()).isEqualTo("DEP-2026-0025");
        verifyNoInteractions(auditoria, outboxService);
    }

    @Test
    @DisplayName("DepositoService.buscarPorNumero lanza DepositoNotFoundException si no existe")
    void buscarDepositoPorNumeroNoEncontrado() {
        when(depositoRepository.findByNumeroDeposito("DEP-NO-EXISTE")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> depositoService.buscarPorNumero("DEP-NO-EXISTE"))
                .isInstanceOf(DepositoNotFoundException.class)
                .hasMessageContaining("DEP-NO-EXISTE");
    }

    @Test
    @DisplayName("BeneficiarioService.buscarPorDni retorna DTO mínimo sin PII adicional")
    void buscarBeneficiarioPorDniExitoso() {
        Beneficiario benDni = Beneficiario.builder()
                .idBeneficiario(12L)
                .dni("90000012")
                .nombres("Maria")
                .apellidos("Quispe")
                .telefono("999111222")
                .correo("maria@example.invalid")
                .direccion("Av. Siempre Viva 123")
                .build();

        when(beneficiarioRepository.findByDni("90000012")).thenReturn(Optional.of(benDni));

        BeneficiarioBusquedaResponse response = beneficiarioService.buscarPorDni("90000012");
        assertThat(response.idBeneficiario()).isEqualTo(12L);
        assertThat(response.dni()).isEqualTo("90000012");
        assertThat(response.nombres()).isEqualTo("Maria");
        assertThat(response.apellidos()).isEqualTo("Quispe");
        verifyNoInteractions(auditoria);
    }

    @Test
    @DisplayName("BeneficiarioService.buscarPorDni oculta el DNI en la excepción 404")
    void buscarBeneficiarioPorDniNoEncontradoSinFugaDni() {
        String dniConsultado = "90000099";
        when(beneficiarioRepository.findByDni(dniConsultado)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> beneficiarioService.buscarPorDni(dniConsultado))
                .isInstanceOf(BeneficiarioNotFoundException.class)
                .hasMessageContaining("[DATO_PROTEGIDO]")
                .hasMessageNotContaining(dniConsultado);
    }

    @Test
    @DisplayName("BeneficiarioService.buscarPorDni rechaza formatos distintos de 8 dígitos sin consultar ni filtrar el valor")
    void buscarBeneficiarioPorDniRechazaFormatoInvalidoSinFugaDni() {
        for (String invalido : new String[] {"", "1234", "123456789", "ABCD1234", "9000005A"}) {
            assertThatThrownBy(() -> beneficiarioService.buscarPorDni(invalido))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("El DNI debe tener exactamente 8 dígitos numéricos");
        }
        assertThatThrownBy(() -> beneficiarioService.buscarPorDni(null))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(beneficiarioRepository, auditoria);
    }
}
