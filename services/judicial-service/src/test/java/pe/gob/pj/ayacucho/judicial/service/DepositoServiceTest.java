package pe.gob.pj.ayacucho.judicial.service;

import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.domain.HistorialDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.dto.DepositoResponse;
import pe.gob.pj.ayacucho.judicial.deposit.dto.DepositoVersionResponse;
import pe.gob.pj.ayacucho.judicial.deposit.dto.NuevaVersionDepositoRequest;
import pe.gob.pj.ayacucho.judicial.deposit.dto.RegistrarDepositoRequest;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.deposit.service.DepositoService;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionNoActivaException;
import pe.gob.pj.ayacucho.judicial.shared.exception.DepositoNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.EstadoInvalidoException;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("DepositoService — Pruebas Unitarias")
class DepositoServiceTest {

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

    private Expediente expediente;
    private Beneficiario beneficiario;
    private DepositoJudicial deposito;
    private DepositoVersion versionVigente;
    private UUID idUsuario;

    @BeforeEach
    void setUp() {
        idUsuario = UUID.randomUUID();
        expediente = Expediente.builder().idExpediente(1L).numeroExpediente("00347-2024-0-AYAC-JR-FA-01").build();
        beneficiario = Beneficiario.builder().idBeneficiario(10L).dni("12345678").nombres("Juan").apellidos("Pérez").build();
        deposito = DepositoJudicial.builder()
            .idDeposito(100L)
            .expediente(expediente)
            .beneficiario(beneficiario)
            .numeroDeposito("DEP-2024-0001")
            .depositante("Empresa ABC")
            .moneda("PEN")
            .monto(new BigDecimal("1500.00"))
            .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
            .fechaEmision(Instant.now())
            .versionControl(0L)
            .build();
        versionVigente = DepositoVersion.builder()
            .idVersion(50L)
            .deposito(deposito)
            .numeroDeposito("DEP-2024-0001")
            .depositante("Empresa ABC")
            .moneda("PEN")
            .monto(new BigDecimal("1500.00"))
            .organoJurisdiccional("1er Juzgado de Familia")
            .secretario("Dr. Sánchez")
            .demandante("Juan Pérez")
            .demandado("Empresa ABC")
            .esVigente(true)
            .build();
    }

    @Test
    @DisplayName("Registrar depósito válido debe crear depósito, versión vigente, historial, auditoría y outbox")
    void registrar_valido_creaTodoTransaccionalmente() {
        RegistrarDepositoRequest req = new RegistrarDepositoRequest(
            1L, 10L, "DEP-2024-0001", "Empresa ABC", "PEN",
            new BigDecimal("1500.00"), Instant.now(),
            "1er Juzgado de Familia", "Dr. Sánchez", "Juan Pérez", "Empresa ABC", "Alimentos"
        );

        when(expedienteRepository.findById(1L)).thenReturn(Optional.of(expediente));
        when(depositoRepository.findByNumeroDeposito("DEP-2024-0001")).thenReturn(Optional.empty());
        when(beneficiarioRepository.findById(10L)).thenReturn(Optional.of(beneficiario));
        when(asociacionRepository.findAsociacionVigenteParaConsulta(eq(1L), eq(10L), eq(EstadoAsociacion.ACTIVO), any(Instant.class)))
            .thenReturn(Optional.of(BeneficiarioExpediente.builder().idRelacion(1L).build()));
        when(depositoRepository.save(any(DepositoJudicial.class))).thenReturn(deposito);
        when(versionRepository.save(any(DepositoVersion.class))).thenReturn(versionVigente);

        DepositoResponse resp = depositoService.registrar(req, idUsuario, "127.0.0.1");

        assertThat(resp).isNotNull();
        assertThat(resp.idDeposito()).isEqualTo(100L);
        assertThat(resp.numeroDeposito()).isEqualTo("DEP-2024-0001");

        verify(depositoRepository).save(any(DepositoJudicial.class));
        verify(versionRepository).save(any(DepositoVersion.class));
        verify(historialRepository).save(any(HistorialDeposito.class));
        verify(auditoria).registrar(eq(idUsuario), eq("DEPOSITO_REGISTRADO"), eq("deposito_judicial"), anyString(), anyString(), anyString());
        verify(outboxService).registrarEvento(eq("DEPOSITO_REGISTRADO"), eq("deposito_judicial"), anyString(), anyString());
    }

    @Test
    @DisplayName("Registrar depósito con número duplicado debe lanzar DataIntegrityViolationException")
    void registrar_numeroDuplicado_lanzaExcepcion() {
        RegistrarDepositoRequest req = new RegistrarDepositoRequest(
            1L, null, "DEP-2024-0001", "Empresa ABC", "PEN",
            new BigDecimal("1500.00"), Instant.now(),
            "1er Juzgado", "Sec", "Dem", "Ddo", null
        );

        when(expedienteRepository.findById(1L)).thenReturn(Optional.of(expediente));
        when(depositoRepository.findByNumeroDeposito("DEP-2024-0001")).thenReturn(Optional.of(deposito));

        assertThatThrownBy(() -> depositoService.registrar(req, idUsuario, "127.0.0.1"))
            .isInstanceOf(DataIntegrityViolationException.class);

        verify(depositoRepository, never()).save(any());
    }

    @Test
    @DisplayName("Registrar depósito con beneficiario sin asociación activa debe lanzar AsociacionNoActivaException")
    void registrar_beneficiarioSinAsociacion_lanzaExcepcion() {
        RegistrarDepositoRequest req = new RegistrarDepositoRequest(
            1L, 10L, "DEP-2024-0001", "Empresa ABC", "PEN",
            new BigDecimal("1500.00"), Instant.now(),
            "1er Juzgado", "Sec", "Dem", "Ddo", null
        );

        when(expedienteRepository.findById(1L)).thenReturn(Optional.of(expediente));
        when(depositoRepository.findByNumeroDeposito("DEP-2024-0001")).thenReturn(Optional.empty());
        when(beneficiarioRepository.findById(10L)).thenReturn(Optional.of(beneficiario));
        when(asociacionRepository.findAsociacionVigenteParaConsulta(eq(1L), eq(10L), eq(EstadoAsociacion.ACTIVO), any(Instant.class)))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() -> depositoService.registrar(req, idUsuario, "127.0.0.1"))
            .isInstanceOf(AsociacionNoActivaException.class);

        verify(depositoRepository, never()).save(any());
    }

    @Test
    @DisplayName("Crear nueva versión debe desactivar la versión anterior e insertar la nueva versión")
    void crearNuevaVersion_valida_desactivaAnteriorYInsertaNueva() {
        NuevaVersionDepositoRequest req = new NuevaVersionDepositoRequest(
            "1er Juzgado de Familia Actualizado", "Dr. Sánchez", "Juan Pérez", "Empresa ABC",
            "Empresa ABC SAC", new BigDecimal("1800.00"), "PEN", "Ajuste de monto", "Resolución N° 12"
        );

        DepositoVersion nuevaVersion = DepositoVersion.builder()
            .idVersion(51L)
            .deposito(deposito)
            .numeroDeposito("DEP-2024-0001")
            .organoJurisdiccional("1er Juzgado de Familia Actualizado")
            .monto(new BigDecimal("1800.00"))
            .esVigente(true)
            .build();

        when(depositoRepository.findById(100L)).thenReturn(Optional.of(deposito));
        when(versionRepository.desactivarVersionesVigentesPrevias(100L)).thenReturn(1);
        when(versionRepository.save(any(DepositoVersion.class))).thenReturn(nuevaVersion);

        DepositoVersionResponse resp = depositoService.crearNuevaVersion(100L, req, idUsuario, "127.0.0.1");

        assertThat(resp).isNotNull();
        assertThat(resp.idVersion()).isEqualTo(51L);
        assertThat(resp.esVigente()).isTrue();

        verify(versionRepository).desactivarVersionesVigentesPrevias(100L);
        verify(versionRepository).save(any(DepositoVersion.class));
        verify(historialRepository).save(any(HistorialDeposito.class));
        verify(auditoria).registrar(eq(idUsuario), eq("DEPOSITO_VERSIONADO"), eq("deposito_version"), anyString(), anyString(), anyString());
        verify(outboxService).registrarEvento(eq("DEPOSITO_VERSIONADO"), eq("deposito_version"), anyString(), anyString());
    }

    @Test
    @DisplayName("Crear nueva versión sobre depósito terminal (COBRADO_TOTAL) debe lanzar EstadoInvalidoException")
    void crearNuevaVersion_depositoTerminal_lanzaExcepcion() {
        deposito.setEstadoDeposito(EstadoDeposito.COBRADO_TOTAL);
        when(depositoRepository.findById(100L)).thenReturn(Optional.of(deposito));

        NuevaVersionDepositoRequest req = new NuevaVersionDepositoRequest(
            "Juzgado", "Sec", "Dem", "Ddo", "Dep", BigDecimal.TEN, "PEN", null, "Cambio"
        );

        assertThatThrownBy(() -> depositoService.crearNuevaVersion(100L, req, idUsuario, "127.0.0.1"))
            .isInstanceOf(EstadoInvalidoException.class)
            .hasMessageContaining("terminal");

        verify(versionRepository, never()).save(any());
    }

    @Test
    @DisplayName("consultarVersionVigente debe retornar versión con esVigente=true")
    void consultarVersionVigente_retornaVersion() {
        when(versionRepository.findVersionVigente(100L)).thenReturn(Optional.of(versionVigente));

        DepositoVersionResponse resp = depositoService.consultarVersionVigente(100L);

        assertThat(resp).isNotNull();
        assertThat(resp.idVersion()).isEqualTo(50L);
        assertThat(resp.esVigente()).isTrue();
    }

    @Test
    @DisplayName("consultarTodasVersiones debe lanzar DepositoNotFoundException si el depósito no existe")
    void consultarTodasVersiones_depositoInexistente_lanzaExcepcion() {
        when(depositoRepository.existsById(999L)).thenReturn(false);

        assertThatThrownBy(() -> depositoService.consultarTodasVersiones(999L))
            .isInstanceOf(DepositoNotFoundException.class)
            .hasMessageContaining("999");

        verify(depositoRepository).existsById(999L);
        verify(versionRepository, never()).findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(any());
    }

    @Test
    @DisplayName("consultarTodasVersiones debe retornar lista vacía cuando el depósito existe pero no tiene versiones")
    void consultarTodasVersiones_depositoExistenteSinVersiones_retornaListaVacia() {
        when(depositoRepository.existsById(100L)).thenReturn(true);
        when(versionRepository.findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(100L))
            .thenReturn(List.of());

        List<DepositoVersionResponse> lista = depositoService.consultarTodasVersiones(100L);

        assertThat(lista).isEmpty();
        verify(depositoRepository).existsById(100L);
        verify(versionRepository).findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(100L);
    }

    @Test
    @DisplayName("consultarTodasVersiones debe retornar lista histórica sin alterar contenido ni orden del repositorio")
    void consultarTodasVersiones_retornaLista() {
        Instant t0 = Instant.parse("2026-11-26T08:00:00Z");
        DepositoVersion versionHistorica = DepositoVersion.builder()
            .idVersion(50L)
            .deposito(deposito)
            .numeroDeposito("DEP-2024-0001")
            .depositante("Empresa ABC")
            .moneda("PEN")
            .monto(new BigDecimal("1500.00"))
            .organoJurisdiccional("1er Juzgado de Familia")
            .secretario("Dr. Sánchez")
            .demandante("Juan Pérez")
            .demandado("Empresa ABC")
            .esVigente(false)
            .creadoEn(t0)
            .build();
        DepositoVersion versionActual = DepositoVersion.builder()
            .idVersion(51L)
            .deposito(deposito)
            .numeroDeposito("DEP-2024-0001")
            .depositante("Empresa ABC SAC")
            .moneda("PEN")
            .monto(new BigDecimal("1800.00"))
            .organoJurisdiccional("1er Juzgado de Familia")
            .secretario("Dr. Sánchez")
            .demandante("Juan Pérez")
            .demandado("Empresa ABC")
            .esVigente(true)
            .creadoEn(t0)
            .build();

        when(depositoRepository.existsById(100L)).thenReturn(true);
        when(versionRepository.findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(100L))
            .thenReturn(List.of(versionActual, versionHistorica));

        List<DepositoVersionResponse> lista = depositoService.consultarTodasVersiones(100L);

        assertThat(lista).hasSize(2);
        assertThat(lista)
            .extracting(DepositoVersionResponse::idVersion, DepositoVersionResponse::monto, DepositoVersionResponse::esVigente)
            .containsExactly(
                tuple(51L, new BigDecimal("1800.00"), true),
                tuple(50L, new BigDecimal("1500.00"), false)
            );
        verify(depositoRepository).existsById(100L);
        verify(versionRepository).findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(100L);
    }
}
