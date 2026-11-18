package pe.gob.pj.ayacucho.judicial.service;

import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.exception.AutoaprobacionException;
import pe.gob.pj.ayacucho.judicial.shared.exception.SolicitudNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("SolicitudCambioService — Pruebas Unitarias")
class SolicitudCambioServiceTest {

    @Mock
    private SolicitudCambioRepository solicitudRepository;

    @Mock
    private DepositoJudicialRepository depositoRepository;

    @Mock
    private ExpedienteRepository expedienteRepository;

    @Mock
    private AuditoriaJudicialService auditoria;

    @Mock
    private OutboxService outboxService;

    @InjectMocks
    private SolicitudCambioService solicitudService;

    private UUID usuarioRegistrador;
    private UUID usuarioValidador;
    private SolicitudCambio solicitudPendiente;

    @BeforeEach
    void setUp() {
        usuarioRegistrador = UUID.randomUUID();
        usuarioValidador = UUID.randomUUID();
        solicitudPendiente = SolicitudCambio.builder()
            .idSolicitudCambio(1L)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.MODIFICACION_DEPOSITO)
            .datosPropuestos("{\"monto\":2000.00}")
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();
    }

    @Test
    @DisplayName("Registrar solicitud válida debe guardarse en estado PENDIENTE")
    void registrar_valida_guardaEnPendiente() {
        RegistrarSolicitudCambioRequest req = new RegistrarSolicitudCambioRequest(
            100L, null, TipoCambio.MODIFICACION_DEPOSITO, "{\"monto\":1500.00}", "{\"monto\":2000.00}", null
        );

        when(depositoRepository.findById(100L)).thenReturn(Optional.of(DepositoJudicial.builder().idDeposito(100L).build()));
        when(solicitudRepository.save(any(SolicitudCambio.class))).thenReturn(solicitudPendiente);

        SolicitudCambioResponse resp = solicitudService.registrar(req, usuarioRegistrador, "127.0.0.1");

        assertThat(resp).isNotNull();
        assertThat(resp.estadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(resp.idUsuarioRegistra()).isEqualTo(usuarioRegistrador);

        verify(solicitudRepository).save(any(SolicitudCambio.class));
        verify(auditoria).registrar(eq(usuarioRegistrador), eq("SOLICITUD_REGISTRADA"), eq("solicitud_cambio"), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("Aprobar por validador diferente al registrador debe aprobar exitosamente (cuatro ojos)")
    void aprobar_validadorDiferente_apruebaExitosamente() {
        when(solicitudRepository.findById(1L)).thenReturn(Optional.of(solicitudPendiente));
        when(solicitudRepository.save(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));

        SolicitudCambioResponse resp = solicitudService.aprobar(1L, usuarioValidador, "127.0.0.1");

        assertThat(resp.estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        assertThat(resp.idUsuarioValida()).isEqualTo(usuarioValidador);
        assertThat(resp.fechaValidacion()).isNotNull();

        verify(auditoria).registrar(eq(usuarioValidador), eq("SOLICITUD_APROBADA"), eq("solicitud_cambio"), eq("1"), anyString(), anyString());
        verify(outboxService).registrarEvento(eq("SOLICITUD_APROBADA"), eq("solicitud_cambio"), eq("1"), anyString());
    }

    @Test
    @DisplayName("Aprobar por el MISMO usuario registrador debe lanzar AutoaprobacionException (cuatro ojos)")
    void aprobar_mismoUsuario_lanzaAutoaprobacionException() {
        when(solicitudRepository.findById(1L)).thenReturn(Optional.of(solicitudPendiente));

        assertThatThrownBy(() -> solicitudService.aprobar(1L, usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(AutoaprobacionException.class)
            .hasMessageContaining("cuatro ojos");

        verify(solicitudRepository, never()).save(any());
        verify(outboxService, never()).registrarEvento(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Observar solicitud con motivo válido debe transicionar a OBSERVADA")
    void observar_motivoValido_cambiaAObservada() {
        when(solicitudRepository.findById(1L)).thenReturn(Optional.of(solicitudPendiente));
        when(solicitudRepository.save(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));

        SolicitudCambioResponse resp = solicitudService.observar(1L, "Falta firma digital en proveído", usuarioValidador, "127.0.0.1");

        assertThat(resp.estadoSolicitud()).isEqualTo(EstadoSolicitud.OBSERVADA);
        assertThat(resp.motivoObservacion()).isEqualTo("Falta firma digital en proveído");
        assertThat(resp.idUsuarioValida()).isEqualTo(usuarioValidador);

        verify(auditoria).registrar(eq(usuarioValidador), eq("SOLICITUD_OBSERVADA"), eq("solicitud_cambio"), eq("1"), anyString(), anyString());
    }

    @Test
    @DisplayName("Observar solicitud sin motivo debe lanzar IllegalArgumentException")
    void observar_sinMotivo_lanzaExcepcion() {
        assertThatThrownBy(() -> solicitudService.observar(1L, "   ", usuarioValidador, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("obligatorio");

        verify(solicitudRepository, never()).save(any());
    }

    @Test
    @DisplayName("Rechazar solicitud con motivo válido debe transicionar a RECHAZADA")
    void rechazar_motivoValido_cambiaARechazada() {
        when(solicitudRepository.findById(1L)).thenReturn(Optional.of(solicitudPendiente));
        when(solicitudRepository.save(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));

        SolicitudCambioResponse resp = solicitudService.rechazar(1L, "Depósito no corresponde a este juzgado", usuarioValidador, "127.0.0.1");

        assertThat(resp.estadoSolicitud()).isEqualTo(EstadoSolicitud.RECHAZADA);
        assertThat(resp.motivoObservacion()).isEqualTo("Depósito no corresponde a este juzgado");
        assertThat(resp.idUsuarioValida()).isEqualTo(usuarioValidador);

        verify(auditoria).registrar(eq(usuarioValidador), eq("SOLICITUD_RECHAZADA"), eq("solicitud_cambio"), eq("1"), anyString(), anyString());
    }

    @Test
    @DisplayName("Rechazar solicitud sin motivo debe lanzar IllegalArgumentException")
    void rechazar_sinMotivo_lanzaExcepcion() {
        assertThatThrownBy(() -> solicitudService.rechazar(1L, "", usuarioValidador, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("obligatorio");

        verify(solicitudRepository, never()).save(any());
    }

    @Test
    @DisplayName("listarPendientes debe retornar solo solicitudes en estado PENDIENTE")
    void listarPendientes_retornaLista() {
        when(solicitudRepository.findByEstadoSolicitud(EstadoSolicitud.PENDIENTE))
            .thenReturn(List.of(solicitudPendiente));

        List<SolicitudCambioResponse> lista = solicitudService.listarPendientes();

        assertThat(lista).hasSize(1);
        assertThat(lista.get(0).idSolicitudCambio()).isEqualTo(1L);
    }

    @Test
    @DisplayName("buscarPorId inexistente debe lanzar SolicitudNotFoundException")
    void buscarPorId_inexistente_lanzaExcepcion() {
        when(solicitudRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> solicitudService.buscarPorId(999L))
            .isInstanceOf(SolicitudNotFoundException.class);
    }
}
