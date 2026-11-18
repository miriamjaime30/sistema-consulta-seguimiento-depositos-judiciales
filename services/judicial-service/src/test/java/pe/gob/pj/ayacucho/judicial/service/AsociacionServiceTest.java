package pe.gob.pj.ayacucho.judicial.service;

import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.AsociacionResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.CrearAsociacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.AsociacionService;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionDuplicadaException;
import pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionNoActivaException;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.ExpedienteNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("AsociacionService — Pruebas Unitarias")
class AsociacionServiceTest {

    @Mock
    private BeneficiarioExpedienteRepository asociacionRepository;

    @Mock
    private BeneficiarioRepository beneficiarioRepository;

    @Mock
    private ExpedienteRepository expedienteRepository;

    @Mock
    private AuditoriaJudicialService auditoria;

    @InjectMocks
    private AsociacionService asociacionService;

    private Beneficiario beneficiario;
    private Expediente expediente;
    private BeneficiarioExpediente asociacionActiva;
    private UUID idUsuario;

    @BeforeEach
    void setUp() {
        idUsuario = UUID.randomUUID();
        beneficiario = Beneficiario.builder().idBeneficiario(10L).dni("87654321").nombres("Ana").apellidos("Rojas").build();
        expediente = Expediente.builder().idExpediente(20L).numeroExpediente("00100-2024-0-AYAC-JR-FA-01").anio(2024).build();
        asociacionActiva = BeneficiarioExpediente.builder()
            .idRelacion(1L)
            .beneficiario(beneficiario)
            .expediente(expediente)
            .relacionExpediente("DEMANDANTE")
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .autorizado(true)
            .fechaInicio(Instant.now().minusSeconds(3600))
            .build();
    }

    @Test
    @DisplayName("Crear asociación válida debe persistir como ACTIVO y registrar auditoría")
    void crear_valida_persisteYAudita() {
        CrearAsociacionRequest req = new CrearAsociacionRequest(10L, 20L, "DEMANDANTE", null, null, "Observacion");

        when(beneficiarioRepository.findById(10L)).thenReturn(Optional.of(beneficiario));
        when(expedienteRepository.findById(20L)).thenReturn(Optional.of(expediente));
        when(asociacionRepository.findAsociacionActiva(20L, 10L)).thenReturn(Optional.empty());
        when(asociacionRepository.save(any(BeneficiarioExpediente.class))).thenReturn(asociacionActiva);

        AsociacionResponse resp = asociacionService.crear(req, idUsuario, "127.0.0.1");

        assertThat(resp).isNotNull();
        assertThat(resp.idRelacion()).isEqualTo(1L);
        assertThat(resp.estadoAsociacion()).isEqualTo(EstadoAsociacion.ACTIVO);
        assertThat(resp.autorizado()).isTrue();

        verify(asociacionRepository).save(any(BeneficiarioExpediente.class));
        verify(auditoria).registrar(eq(idUsuario), eq("ASOCIACION_CREADA"), eq("beneficiario_expediente"), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("Crear asociación duplicada activa debe lanzar AsociacionDuplicadaException")
    void crear_duplicadaActiva_lanzaExcepcion() {
        CrearAsociacionRequest req = new CrearAsociacionRequest(10L, 20L, "DEMANDANTE", null, null, null);

        when(beneficiarioRepository.findById(10L)).thenReturn(Optional.of(beneficiario));
        when(expedienteRepository.findById(20L)).thenReturn(Optional.of(expediente));
        when(asociacionRepository.findAsociacionActiva(20L, 10L)).thenReturn(Optional.of(asociacionActiva));

        assertThatThrownBy(() -> asociacionService.crear(req, idUsuario, "127.0.0.1"))
            .isInstanceOf(AsociacionDuplicadaException.class);

        verify(asociacionRepository, never()).save(any());
    }

    @Test
    @DisplayName("Crear asociación con beneficiario inexistente debe lanzar BeneficiarioNotFoundException")
    void crear_beneficiarioInexistente_lanzaExcepcion() {
        CrearAsociacionRequest req = new CrearAsociacionRequest(999L, 20L, "DEMANDANTE", null, null, null);
        when(beneficiarioRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> asociacionService.crear(req, idUsuario, "127.0.0.1"))
            .isInstanceOf(BeneficiarioNotFoundException.class);
    }

    @Test
    @DisplayName("Crear asociación con expediente inexistente debe lanzar ExpedienteNotFoundException")
    void crear_expedienteInexistente_lanzaExcepcion() {
        CrearAsociacionRequest req = new CrearAsociacionRequest(10L, 999L, "DEMANDANTE", null, null, null);
        when(beneficiarioRepository.findById(10L)).thenReturn(Optional.of(beneficiario));
        when(expedienteRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> asociacionService.crear(req, idUsuario, "127.0.0.1"))
            .isInstanceOf(ExpedienteNotFoundException.class);
    }

    @Test
    @DisplayName("Desvincular asociación ACTIVA debe cambiar estado a INACTIVO y retirar autorización")
    void desvincular_activa_cambiaAInactivo() {
        when(asociacionRepository.findById(1L)).thenReturn(Optional.of(asociacionActiva));
        when(asociacionRepository.save(any(BeneficiarioExpediente.class))).thenAnswer(inv -> inv.getArgument(0));

        AsociacionResponse resp = asociacionService.desvincular(1L, "Sentencia consentida", idUsuario, "127.0.0.1");

        assertThat(resp.estadoAsociacion()).isEqualTo(EstadoAsociacion.INACTIVO);
        assertThat(resp.autorizado()).isFalse();
        assertThat(resp.fechaFin()).isNotNull();
        assertThat(resp.motivoDesvinculacion()).isEqualTo("Sentencia consentida");

        verify(auditoria).registrar(eq(idUsuario), eq("ASOCIACION_DESVINCULADA"), eq("beneficiario_expediente"), eq("1"), anyString(), anyString());
    }

    @Test
    @DisplayName("Desvincular asociación ya INACTIVA debe lanzar AsociacionNoActivaException")
    void desvincular_noActiva_lanzaExcepcion() {
        asociacionActiva.setEstadoAsociacion(EstadoAsociacion.INACTIVO);
        when(asociacionRepository.findById(1L)).thenReturn(Optional.of(asociacionActiva));

        assertThatThrownBy(() -> asociacionService.desvincular(1L, "motivo", idUsuario, "127.0.0.1"))
            .isInstanceOf(AsociacionNoActivaException.class);
    }

    @Test
    @DisplayName("Revocar asociación ACTIVA debe cambiar estado a REVOCADO y desautorizar")
    void revocar_activa_cambiaARevocado() {
        when(asociacionRepository.findById(1L)).thenReturn(Optional.of(asociacionActiva));
        when(asociacionRepository.save(any(BeneficiarioExpediente.class))).thenAnswer(inv -> inv.getArgument(0));

        AsociacionResponse resp = asociacionService.revocar(1L, "Orden judicial de revocatoria", idUsuario, "127.0.0.1");

        assertThat(resp.estadoAsociacion()).isEqualTo(EstadoAsociacion.REVOCADO);
        assertThat(resp.autorizado()).isFalse();
        assertThat(resp.fechaFin()).isNotNull();

        verify(auditoria).registrar(eq(idUsuario), eq("ASOCIACION_REVOCADA"), eq("beneficiario_expediente"), eq("1"), anyString(), anyString());
    }

    @Test
    @DisplayName("Historial debe retornar lista de asociaciones ordenadas")
    void historial_retornaLista() {
        when(asociacionRepository.findByBeneficiario_IdBeneficiarioAndExpediente_IdExpedienteOrderByFechaInicioDesc(10L, 20L))
            .thenReturn(List.of(asociacionActiva));

        List<AsociacionResponse> res = asociacionService.historial(10L, 20L);

        assertThat(res).hasSize(1);
        assertThat(res.get(0).idRelacion()).isEqualTo(1L);
    }
}
