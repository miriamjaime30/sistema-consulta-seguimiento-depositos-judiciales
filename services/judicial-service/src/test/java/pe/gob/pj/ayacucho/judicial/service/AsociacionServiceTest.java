package pe.gob.pj.ayacucho.judicial.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.ExpedienteNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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

    private final ObjectMapper objectMapper = new ObjectMapper();
    private AsociacionService asociacionService;

    private Beneficiario beneficiario;
    private Expediente expediente;
    private BeneficiarioExpediente asociacionActiva;
    private UUID idUsuario;

    @BeforeEach
    void setUp() {
        asociacionService = new AsociacionService(
            asociacionRepository, beneficiarioRepository, expedienteRepository, auditoria, objectMapper);
        idUsuario = UUID.randomUUID();
        beneficiario = Beneficiario.builder().idBeneficiario(10L).dni("TESTDNI1").nombres("PERSONA_TEST").apellidos("APELLIDO_TEST").build();
        expediente = Expediente.builder().idExpediente(20L).numeroExpediente("00100-2024-0-AYAC-JR-FA-01").anio(2024).build();
        asociacionActiva = BeneficiarioExpediente.builder()
            .idRelacion(1L)
            .beneficiario(beneficiario)
            .expediente(expediente)
            .relacionExpediente("DEMANDANTE")
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .autorizado(true)
            .fechaInicio(Instant.now().minusSeconds(3600))
            .idUsuarioRegistra(idUsuario)
            .build();
    }

    @Test
    @DisplayName("Crear asociación válida debe persistir como ACTIVO y registrar auditoría")
    void crear_valida_persisteYAudita() {
        CrearAsociacionRequest req = new CrearAsociacionRequest(10L, 20L, "DEMANDANTE", null, null, "Observacion", "00100-2024-0-AYAC-JR-FA-01", "TESTDNI1");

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
        CrearAsociacionRequest req = new CrearAsociacionRequest(10L, 20L, "DEMANDANTE", null, null, null, "00100-2024-0-AYAC-JR-FA-01", "TESTDNI1");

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
        CrearAsociacionRequest req = new CrearAsociacionRequest(999L, 20L, "DEMANDANTE", null, null, null, "00100-2024-0-AYAC-JR-FA-01", "TESTDNI1");
        when(beneficiarioRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> asociacionService.crear(req, idUsuario, "127.0.0.1"))
            .isInstanceOf(BeneficiarioNotFoundException.class);
    }

    @Test
    @DisplayName("Crear asociación con expediente inexistente debe lanzar ExpedienteNotFoundException")
    void crear_expedienteInexistente_lanzaExcepcion() {
        CrearAsociacionRequest req = new CrearAsociacionRequest(10L, 999L, "DEMANDANTE", null, null, null, "00100-2024-0-AYAC-JR-FA-01", "TESTDNI1");
        when(beneficiarioRepository.findById(10L)).thenReturn(Optional.of(beneficiario));
        when(expedienteRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> asociacionService.crear(req, idUsuario, "127.0.0.1"))
            .isInstanceOf(ExpedienteNotFoundException.class);
    }

    @Test
    @DisplayName("Desvincular asociación ACTIVA usa bloqueo pesimista, cambia a INACTIVO y conserva operación ordinaria")
    void desvincular_activa_cambiaAInactivo() throws Exception {
        when(asociacionRepository.findByIdWithLock(1L)).thenReturn(Optional.of(asociacionActiva));
        when(asociacionRepository.save(any(BeneficiarioExpediente.class))).thenAnswer(inv -> inv.getArgument(0));

        AsociacionResponse resp = asociacionService.desvincular(1L, "Sentencia consentida", idUsuario, "127.0.0.1");

        assertThat(resp.estadoAsociacion()).isEqualTo(EstadoAsociacion.INACTIVO);
        assertThat(resp.autorizado()).isFalse();
        assertThat(resp.fechaFin()).isNotNull();
        assertThat(resp.motivoDesvinculacion()).isEqualTo("Sentencia consentida");

        ArgumentCaptor<String> detalleCaptor = ArgumentCaptor.forClass(String.class);
        verify(auditoria).registrar(eq(idUsuario), eq("ASOCIACION_DESVINCULADA"), eq("beneficiario_expediente"), eq("1"), detalleCaptor.capture(), anyString());
        JsonNode json = objectMapper.readTree(detalleCaptor.getValue());
        assertThat(json.get("motivo").asText()).isEqualTo("Sentencia consentida");
    }

    @Test
    @DisplayName("Desvincular asociación inexistente lanza AsociacionNotFoundException (HTTP 404)")
    void desvincular_inexistente_lanzaNotFound() {
        when(asociacionRepository.findByIdWithLock(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> asociacionService.desvincular(999L, "Cierre regular", idUsuario, "127.0.0.1"))
            .isInstanceOf(AsociacionNotFoundException.class);
    }

    @Test
    @DisplayName("Desvincular asociación ya INACTIVA debe lanzar AsociacionNoActivaException")
    void desvincular_noActiva_lanzaExcepcion() {
        asociacionActiva.setEstadoAsociacion(EstadoAsociacion.INACTIVO);
        when(asociacionRepository.findByIdWithLock(1L)).thenReturn(Optional.of(asociacionActiva));

        assertThatThrownBy(() -> asociacionService.desvincular(1L, "motivo", idUsuario, "127.0.0.1"))
            .isInstanceOf(AsociacionNoActivaException.class);
    }

    @Test
    @DisplayName("Desvincular escapa comillas, barras invertidas y saltos de línea en auditoría JSON y rechaza motivos vacíos")
    void desvincular_escapaCaracteresEspecialesYRechazaVacio() throws Exception {
        assertThatThrownBy(() -> asociacionService.desvincular(1L, "   ", idUsuario, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class);

        String motivoEspecial = "Cierre \"Exp. \\ 2026\"\nResolución #1";
        when(asociacionRepository.findByIdWithLock(1L)).thenReturn(Optional.of(asociacionActiva));
        when(asociacionRepository.save(any(BeneficiarioExpediente.class))).thenAnswer(inv -> inv.getArgument(0));

        AsociacionResponse resp = asociacionService.desvincular(1L, motivoEspecial, idUsuario, "127.0.0.1");
        assertThat(resp.estadoAsociacion()).isEqualTo(EstadoAsociacion.INACTIVO);

        ArgumentCaptor<String> detalleCaptor = ArgumentCaptor.forClass(String.class);
        verify(auditoria).registrar(eq(idUsuario), eq("ASOCIACION_DESVINCULADA"), eq("beneficiario_expediente"), eq("1"), detalleCaptor.capture(), anyString());
        JsonNode json = objectMapper.readTree(detalleCaptor.getValue());
        assertThat(json.get("motivo").asText()).isEqualTo(motivoEspecial);
    }

    @Test
    @DisplayName("buscarPorId y listarPorExpediente devuelven datos o 404 cuando no existen")
    void consultasPorIdYExpediente() {
        when(asociacionRepository.findById(1L)).thenReturn(Optional.of(asociacionActiva));
        when(asociacionRepository.findById(404L)).thenReturn(Optional.empty());
        when(expedienteRepository.existsById(20L)).thenReturn(true);
        when(expedienteRepository.existsById(999L)).thenReturn(false);
        when(asociacionRepository.findByExpediente_IdExpedienteOrderByFechaInicioDesc(20L))
            .thenReturn(List.of(asociacionActiva));

        assertThat(asociacionService.buscarPorId(1L).idRelacion()).isEqualTo(1L);
        assertThatThrownBy(() -> asociacionService.buscarPorId(404L))
            .isInstanceOf(AsociacionNotFoundException.class);

        assertThat(asociacionService.listarPorExpediente(20L)).hasSize(1);
        assertThatThrownBy(() -> asociacionService.listarPorExpediente(999L))
            .isInstanceOf(ExpedienteNotFoundException.class);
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
