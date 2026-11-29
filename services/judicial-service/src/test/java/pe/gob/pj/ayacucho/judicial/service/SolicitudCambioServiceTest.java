package pe.gob.pj.ayacucho.judicial.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import pe.gob.pj.ayacucho.judicial.audit.domain.AuditoriaJudicial;
import pe.gob.pj.ayacucho.judicial.audit.repository.AuditoriaJudicialRepository;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.SolicitarRevocacionAsociacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.SubsanarRevocacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.PageResponse;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudActuacionResponse;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.domain.HistorialDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionNoActivaException;
import pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.AutoaprobacionException;
import pe.gob.pj.ayacucho.judicial.shared.exception.DepositoNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.EstadoInvalidoException;
import pe.gob.pj.ayacucho.judicial.shared.exception.ExpedienteNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.SolicitudDuplicadaException;
import pe.gob.pj.ayacucho.judicial.shared.exception.SolicitudNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.UnsatisfiedDependencyException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
    private AuditoriaJudicialRepository auditoriaRepository;

    @Mock
    private OutboxService outboxService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private SolicitudCambioService solicitudService;

    private UUID usuarioRegistrador;
    private UUID usuarioValidador;
    private SolicitudCambio solicitudPendiente;
    private BeneficiarioExpediente asociacionActiva;

    @BeforeEach
    void setUp() {
        solicitudService = new SolicitudCambioService(
            solicitudRepository, depositoRepository, versionRepository, historialRepository,
            expedienteRepository, beneficiarioRepository, asociacionRepository, auditoria,
            auditoriaRepository, outboxService, objectMapper);
        usuarioRegistrador = UUID.randomUUID();
        usuarioValidador = UUID.randomUUID();
        solicitudPendiente = SolicitudCambio.builder()
            .idSolicitudCambio(1L)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.MODIFICACION_DEPOSITO)
            .datosPropuestos("{\"monto\":2000.00}")
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();
        asociacionActiva = BeneficiarioExpediente.builder()
            .idRelacion(50L)
            .beneficiario(Beneficiario.builder().idBeneficiario(10L).dni("TESTDNI1").nombres("Ana").apellidos("Rojas").build())
            .expediente(Expediente.builder().idExpediente(20L).numeroExpediente("00100-2024-0-AYAC-JR-FA-01").anio(2024).build())
            .relacionExpediente("DEMANDANTE")
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .autorizado(true)
            .fechaInicio(Instant.now().minusSeconds(3600))
            .idUsuarioRegistra(usuarioRegistrador)
            .build();
    }

    @Test
    @DisplayName("Registrar solicitud válida de modificación de depósito valida estructura, exige versión vigente y guarda snapshot completo")
    void registrar_valida_guardaEnPendiente() throws Exception {
        Expediente exp = asociacionActiva.getExpediente();
        DepositoJudicial dep = DepositoJudicial.builder()
            .idDeposito(100L)
            .expediente(exp)
            .numeroDeposito("DEP-2026-0100")
            .depositante("Consignante Original")
            .moneda("PEN")
            .monto(new BigDecimal("1500.00"))
            .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
            .build();
        UUID proveidoUuid = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        String proveidoHash = "e".repeat(64);
        DepositoVersion versionVigente = DepositoVersion.builder()
            .idVersion(50L)
            .deposito(dep)
            .numeroDeposito("DEP-2026-0100")
            .depositante("Consignante Original")
            .moneda("PEN")
            .monto(new BigDecimal("1500.00"))
            .organoJurisdiccional("Juzgado Original")
            .secretario("Dr. Original")
            .demandante("Ana Rojas")
            .demandado("Consignante Original")
            .motivoDeposito("Pensión alimenticia")
            .proveidoArchivoUuid(proveidoUuid)
            .proveidoHashSha256(proveidoHash)
            .esVigente(true)
            .build();

        String propuesta = """
            {
              "organoJurisdiccional": "1er Juzgado de Familia",
              "secretario": "Dr. Sánchez",
              "demandante": "Ana Rojas",
              "demandado": "Consignante Original",
              "motivoDeposito": null,
              "motivoCambio": "Rectificación administrativa de órgano y secretario"
            }
            """;

        RegistrarSolicitudCambioRequest req = new RegistrarSolicitudCambioRequest(
            100L, null, TipoCambio.MODIFICACION_DEPOSITO, null, propuesta, null
        );

        when(depositoRepository.findByIdWithLock(100L)).thenReturn(Optional.of(dep));
        when(solicitudRepository.existsByDeposito_IdDepositoAndTipoCambioInAndEstadoSolicitudIn(
            eq(100L), anyCollection(), anyCollection())).thenReturn(false);
        when(versionRepository.findVersionVigente(100L)).thenReturn(Optional.of(versionVigente));
        when(solicitudRepository.saveAndFlush(any(SolicitudCambio.class))).thenAnswer(inv -> {
            SolicitudCambio s = inv.getArgument(0);
            s.setIdSolicitudCambio(1L);
            return s;
        });

        SolicitudCambioResponse resp = solicitudService.registrar(req, usuarioRegistrador, "127.0.0.1");

        assertThat(resp).isNotNull();
        assertThat(resp.estadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(resp.idUsuarioRegistra()).isEqualTo(usuarioRegistrador);

        ArgumentCaptor<SolicitudCambio> captor = ArgumentCaptor.forClass(SolicitudCambio.class);
        verify(depositoRepository).findByIdWithLock(100L);
        verify(versionRepository).findVersionVigente(100L);
        verify(solicitudRepository).saveAndFlush(captor.capture());

        JsonNode anterior = objectMapper.readTree(captor.getValue().getDatosAnteriores());
        assertThat(anterior.get("idVersionVigente").asLong()).isEqualTo(50L);
        assertThat(anterior.get("proveidoArchivoUuid").asText()).isEqualTo(proveidoUuid.toString());
        assertThat(anterior.get("proveidoHashSha256").asText()).isEqualTo(proveidoHash);

        JsonNode propJson = objectMapper.readTree(captor.getValue().getDatosPropuestos());
        assertThat(propJson.has("motivoDeposito")).isTrue();
        assertThat(propJson.get("motivoDeposito").isNull()).isTrue();
        assertThat(propJson.has("proveidoArchivoUuid")).isFalse();
        assertThat(propJson.has("proveidoHashSha256")).isFalse();

        verify(auditoria).registrar(eq(usuarioRegistrador), eq("SOLICITUD_REGISTRADA"), eq("solicitud_cambio"), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("Registrar MODIFICACION_DEPOSITO sin versión vigente lanza EstadoInvalidoException y no guarda")
    void registrarModificacionDeposito_sinVersionVigente_lanzaEstadoInvalidoException() {
        Expediente exp = asociacionActiva.getExpediente();
        DepositoJudicial dep = DepositoJudicial.builder()
            .idDeposito(100L)
            .expediente(exp)
            .numeroDeposito("DEP-2026-0100")
            .depositante("Consignante Original")
            .moneda("PEN")
            .monto(new BigDecimal("1500.00"))
            .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
            .build();

        String propuesta = """
            {
              "organoJurisdiccional": "1er Juzgado de Familia",
              "secretario": "Dr. Sánchez",
              "demandante": "Ana Rojas",
              "demandado": "Consignante Original",
              "motivoCambio": "Sin versión previa"
            }
            """;

        when(depositoRepository.findByIdWithLock(100L)).thenReturn(Optional.of(dep));
        when(solicitudRepository.existsByDeposito_IdDepositoAndTipoCambioInAndEstadoSolicitudIn(
            eq(100L), anyCollection(), anyCollection())).thenReturn(false);
        when(versionRepository.findVersionVigente(100L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(100L, null, TipoCambio.MODIFICACION_DEPOSITO, null, propuesta, null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(EstadoInvalidoException.class)
            .hasMessageContaining("versión vigente");

        verify(solicitudRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("Aprobar por validador diferente al registrador debe aprobar exitosamente (cuatro ojos)")
    void aprobar_validadorDiferente_apruebaExitosamente() {
        SolicitudCambio anulacionPendiente = SolicitudCambio.builder()
            .idSolicitudCambio(1L)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.ANULACION_DEPOSITO)
            .datosPropuestos("{\"motivo\":\"Error de registro\"}")
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();
        when(solicitudRepository.findByIdWithLock(1L)).thenReturn(Optional.of(anulacionPendiente));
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
        when(solicitudRepository.findByIdWithLock(1L)).thenReturn(Optional.of(solicitudPendiente));

        assertThatThrownBy(() -> solicitudService.aprobar(1L, usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(AutoaprobacionException.class)
            .hasMessageContaining("cuatro ojos");

        verify(solicitudRepository, never()).save(any());
        verify(outboxService, never()).registrarEvento(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Observar solicitud con motivo válido debe transicionar a OBSERVADA")
    void observar_motivoValido_cambiaAObservada() {
        when(solicitudRepository.findByIdWithLock(1L)).thenReturn(Optional.of(solicitudPendiente));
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
        when(solicitudRepository.findByIdWithLock(1L)).thenReturn(Optional.of(solicitudPendiente));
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
    @DisplayName("listarPendientes debe retornar página de solicitudes en estado PENDIENTE autorizadas")
    void listarPendientes_retornaLista() {
        var pageable = PageRequest.of(0, 20, org.springframework.data.domain.Sort.by(
            org.springframework.data.domain.Sort.Order.asc("fechaRegistro"),
            org.springframework.data.domain.Sort.Order.asc("idSolicitudCambio")));
        when(solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(
            eq(EstadoSolicitud.PENDIENTE), anyCollection(), eq(pageable)))
            .thenReturn(new PageImpl<>(List.of(solicitudPendiente), pageable, 1));

        PageResponse<SolicitudCambioResponse> pagina = solicitudService.listarPendientes(
            Set.of(SolicitudCambioService.AUTHORITY_DEPOSITO_VALIDAR), 0, 20, null);

        assertThat(pagina.content()).hasSize(1);
        assertThat(pagina.content().get(0).idSolicitudCambio()).isEqualTo(1L);
        assertThat(pagina.totalElements()).isEqualTo(1L);
        assertThat(pagina.page()).isZero();
        assertThat(pagina.size()).isEqualTo(20);
        assertThat(pagina.first()).isTrue();
        assertThat(pagina.last()).isTrue();
    }

    @Test
    @DisplayName("buscarPorId inexistente debe lanzar SolicitudNotFoundException")
    void buscarPorId_inexistente_lanzaExcepcion() {
        when(solicitudRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> solicitudService.buscarPorId(999L))
            .isInstanceOf(SolicitudNotFoundException.class);
    }

    // ── Casos de revocación de asociaciones en flujo cuatro ojos ─────────────

    @Test
    @DisplayName("Crear solicitud de revocación deja asociación ACTIVA y guarda solicitud PENDIENTE")
    void solicitarRevocacion_valida_creaSolicitudSinRevocarAsociacion() throws Exception {
        String motivoConEspeciales = "Resolución \"N° 12\\2026\"\nCese de patrocinio";
        when(asociacionRepository.findByIdWithLock(50L)).thenReturn(Optional.of(asociacionActiva));
        when(solicitudRepository.existsByBeneficiarioExpediente_IdRelacionAndTipoCambioAndEstadoSolicitudIn(
            eq(50L), eq(TipoCambio.REVOCACION_ASOCIACION), anyList())).thenReturn(false);
        when(solicitudRepository.save(any(SolicitudCambio.class))).thenAnswer(inv -> {
            SolicitudCambio s = inv.getArgument(0);
            s.setIdSolicitudCambio(77L);
            return s;
        });

        SolicitudCambioResponse resp = solicitudService.solicitarRevocacionAsociacion(
            50L, new SolicitarRevocacionAsociacionRequest(motivoConEspeciales, "b".repeat(64)),
            usuarioRegistrador, "10.0.0.5");

        assertThat(resp.idSolicitudCambio()).isEqualTo(77L);
        assertThat(resp.idRelacion()).isEqualTo(50L);
        assertThat(resp.tipoCambio()).isEqualTo(TipoCambio.REVOCACION_ASOCIACION);
        assertThat(resp.estadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(asociacionActiva.getEstadoAsociacion()).isEqualTo(EstadoAsociacion.ACTIVO);
        assertThat(asociacionActiva.isAutorizado()).isTrue();
        JsonNode propuesta = objectMapper.readTree(resp.datosPropuestos());
        assertThat(propuesta.get("motivo").asText()).isEqualTo(motivoConEspeciales);
    }

    @Test
    @DisplayName("Solicitar revocación rechaza asociación inexistente (404), ya revocada (422) o duplicada (409)")
    void solicitarRevocacion_rechazaInexistenteNoActivaODuplicada() {
        when(asociacionRepository.findByIdWithLock(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> solicitudService.solicitarRevocacionAsociacion(
            404L, new SolicitarRevocacionAsociacionRequest("Motivo"), usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(AsociacionNotFoundException.class);

        asociacionActiva.setEstadoAsociacion(EstadoAsociacion.REVOCADO);
        when(asociacionRepository.findByIdWithLock(50L)).thenReturn(Optional.of(asociacionActiva));
        assertThatThrownBy(() -> solicitudService.solicitarRevocacionAsociacion(
            50L, new SolicitarRevocacionAsociacionRequest("Motivo"), usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(AsociacionNoActivaException.class);

        asociacionActiva.setEstadoAsociacion(EstadoAsociacion.ACTIVO);
        when(solicitudRepository.existsByBeneficiarioExpediente_IdRelacionAndTipoCambioAndEstadoSolicitudIn(
            eq(50L), eq(TipoCambio.REVOCACION_ASOCIACION), anyList())).thenReturn(true);
        assertThatThrownBy(() -> solicitudService.solicitarRevocacionAsociacion(
            50L, new SolicitarRevocacionAsociacionRequest("Motivo"), usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(SolicitudDuplicadaException.class);
        verify(solicitudRepository, never()).save(any());
    }

    @Test
    @DisplayName("Aprobar revocación bloquea en orden solicitud->asociación y revoca atómicamente con trazabilidad")
    void aprobarRevocacion_validadorDistinto_bloqueaEnOrdenYRevocaAtomicamente() {
        SolicitudCambio solicitudRevocacion = SolicitudCambio.builder()
            .idSolicitudCambio(80L)
            .beneficiarioExpediente(asociacionActiva)
            .expediente(asociacionActiva.getExpediente())
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .datosPropuestos("{\"motivo\":\"Mandato revocado por resolución\"}")
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();

        when(solicitudRepository.findByIdWithLock(80L)).thenReturn(Optional.of(solicitudRevocacion));
        when(asociacionRepository.findByIdWithLock(50L)).thenReturn(Optional.of(asociacionActiva));
        when(solicitudRepository.save(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));
        when(asociacionRepository.save(any(BeneficiarioExpediente.class))).thenAnswer(inv -> inv.getArgument(0));

        SolicitudCambioResponse resp = solicitudService.aprobar(
            80L, usuarioValidador, "10.0.0.8", Set.of("ASOCIACION_REVOCAR_VALIDAR"));

        assertThat(resp.estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        assertThat(resp.idUsuarioValida()).isEqualTo(usuarioValidador);
        assertThat(asociacionActiva.getEstadoAsociacion()).isEqualTo(EstadoAsociacion.REVOCADO);
        assertThat(asociacionActiva.isAutorizado()).isFalse();
        assertThat(asociacionActiva.getIdUsuarioRevoca()).isEqualTo(usuarioValidador);
        assertThat(asociacionActiva.getIdSolicitudRevocacion()).isEqualTo(80L);

        InOrder ordenBloqueos = inOrder(solicitudRepository, asociacionRepository);
        ordenBloqueos.verify(solicitudRepository).findByIdWithLock(80L);
        ordenBloqueos.verify(asociacionRepository).findByIdWithLock(50L);

        verify(auditoria).registrar(eq(usuarioValidador), eq("ASOCIACION_REVOCADA"), eq("beneficiario_expediente"), eq("50"), anyString(), eq("10.0.0.8"));
        verify(auditoria).registrar(eq(usuarioValidador), eq("SOLICITUD_APROBADA"), eq("solicitud_cambio"), eq("80"), anyString(), eq("10.0.0.8"));
        verify(outboxService).registrarEvento(eq("SOLICITUD_APROBADA"), eq("solicitud_cambio"), eq("80"), anyString());
    }

    @Test
    @DisplayName("Doble aprobación: mismo validador es idempotente sin repetir efectos y otro validador falla")
    void aprobar_dobleAprobacion_idempotenteSinRepetirEfectosYOtroValidadorRechazado() {
        SolicitudCambio yaAprobada = SolicitudCambio.builder()
            .idSolicitudCambio(81L)
            .beneficiarioExpediente(asociacionActiva)
            .idUsuarioRegistra(usuarioRegistrador)
            .idUsuarioValida(usuarioValidador)
            .fechaValidacion(Instant.now().minusSeconds(60))
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .datosPropuestos("{\"motivo\":\"Revocación aprobada\"}")
            .estadoSolicitud(EstadoSolicitud.APROBADA)
            .build();
        when(solicitudRepository.findByIdWithLock(81L)).thenReturn(Optional.of(yaAprobada));

        // 1. Reintento idempotente del mismo validador: sin mutaciones ni eventos duplicados
        SolicitudCambioResponse retryResp = solicitudService.aprobar(81L, usuarioValidador, "127.0.0.1");
        assertThat(retryResp.estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        assertThat(retryResp.idUsuarioValida()).isEqualTo(usuarioValidador);
        verify(solicitudRepository, never()).save(any());
        verify(asociacionRepository, never()).save(any());
        verify(auditoria, never()).registrar(any(), any(), any(), any(), any(), any());
        verify(outboxService, never()).registrarEvento(any(), any(), any(), any());

        // 2. Segundo validador distinto intentando re-aprobar solicitud ya aprobada
        UUID otroValidador = UUID.randomUUID();
        assertThatThrownBy(() -> solicitudService.aprobar(81L, otroValidador, "127.0.0.1"))
            .isInstanceOf(EstadoInvalidoException.class);
        verify(asociacionRepository, never()).save(any());
    }

    @Test
    @DisplayName("No aprueba REVOCACION_ASOCIACION si asociación dejó de estar ACTIVA ni si validador solo tiene DEPOSITO_VALIDAR")
    void aprobarRevocacion_asociacionInactivaOSinAuthorityDedica_rechazaSinGuardar() {
        SolicitudCambio solicitudRevocacion = SolicitudCambio.builder()
            .idSolicitudCambio(82L)
            .beneficiarioExpediente(asociacionActiva)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .datosPropuestos("{\"motivo\":\"Revocación\"}")
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();
        when(solicitudRepository.findByIdWithLock(82L)).thenReturn(Optional.of(solicitudRevocacion));

        // Authority DEPOSITO_VALIDAR no habilita REVOCACION_ASOCIACION
        assertThatThrownBy(() -> solicitudService.aprobar(
            82L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(AccessDeniedException.class);

        // Asociación ya inactiva impide aprobar y preserva solicitud PENDIENTE
        asociacionActiva.setEstadoAsociacion(EstadoAsociacion.INACTIVO);
        when(asociacionRepository.findByIdWithLock(50L)).thenReturn(Optional.of(asociacionActiva));
        assertThatThrownBy(() -> solicitudService.aprobar(
            82L, usuarioValidador, "127.0.0.1", Set.of("ASOCIACION_REVOCAR_VALIDAR")))
            .isInstanceOf(AsociacionNoActivaException.class);

        assertThat(solicitudRevocacion.getEstadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        verify(solicitudRepository, never()).save(any());
        verify(outboxService, never()).registrarEvento(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Rechazar y observar escapan caracteres especiales JSONB y rechazar solicitud RECHAZADA lanza error terminal")
    void observarYRechazar_escapanCaracteresEspecialesYValidanEstadoTerminal() throws Exception {
        String motivoConEspeciales = "Observado \"doc \\ anexo\"\nlínea 2";
        when(solicitudRepository.findByIdWithLock(1L)).thenReturn(Optional.of(solicitudPendiente));
        when(solicitudRepository.save(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));

        solicitudService.observar(1L, motivoConEspeciales, usuarioValidador, "127.0.0.1");
        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(auditoria).registrar(eq(usuarioValidador), eq("SOLICITUD_OBSERVADA"), eq("solicitud_cambio"), eq("1"), jsonCaptor.capture(), anyString());
        JsonNode obsJson = objectMapper.readTree(jsonCaptor.getValue());
        assertThat(obsJson.get("motivoObservacion").asText()).isEqualTo(motivoConEspeciales);
        assertThat(obsJson.has("motivo")).isFalse();

        // Una vez RECHAZADA, no se puede aprobar ni observar
        solicitudPendiente.setEstadoSolicitud(EstadoSolicitud.RECHAZADA);
        assertThatThrownBy(() -> solicitudService.aprobar(1L, usuarioValidador, "127.0.0.1"))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("TASK-RBAC-07: Subsanación exitosa, control de autoría/authority, regla documento, no-Outbox e idempotencia")
    void subsanarRevocacion_autoridadAutoriaReglaDocumentoEIdempotencia() {
        UUID otroOperador = UUID.randomUUID();
        String hashValido = "c".repeat(64);
        SolicitudCambio solicitudObservada = SolicitudCambio.builder()
            .idSolicitudCambio(90L)
            .beneficiarioExpediente(asociacionActiva)
            .expediente(asociacionActiva.getExpediente())
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .datosPropuestos("{\"motivo\":\"Mandato revocado\"}")
            .estadoSolicitud(EstadoSolicitud.OBSERVADA)
            .idUsuarioValida(usuarioValidador)
            .idUsuarioObserva(usuarioValidador)
            .motivoObservacion("Falta adjuntar resolución")
            .validadoresObservadores("[\"" + usuarioValidador + "\"]")
            .build();

        // Sin authority -> AccessDeniedException
        assertThatThrownBy(() -> solicitudService.subsanarRevocacionAsociacion(
            50L, 90L, new SubsanarRevocacionRequest("Respuesta"), usuarioRegistrador, "10.0.0.1",
            Set.of("ASOCIACION_CONSULTAR")))
            .isInstanceOf(AccessDeniedException.class);

        // Regla documento: presentaDocumento=true sin hash -> IllegalArgumentException
        assertThatThrownBy(() -> solicitudService.subsanarRevocacionAsociacion(
            50L, 90L, new SubsanarRevocacionRequest("Adjunto resolución", true, "  "),
            usuarioRegistrador, "10.0.0.1", Set.of("ASOCIACION_REVOCAR_SOLICITAR")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("SHA-256");

        when(solicitudRepository.findByIdWithLock(90L)).thenReturn(Optional.of(solicitudObservada));
        when(asociacionRepository.findByIdWithLock(50L)).thenReturn(Optional.of(asociacionActiva));
        when(solicitudRepository.save(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));

        // Otro usuario con la misma authority no puede subsanar
        assertThatThrownBy(() -> solicitudService.subsanarRevocacionAsociacion(
            50L, 90L, new SubsanarRevocacionRequest("Intento tercero"), otroOperador, "10.0.0.2",
            Set.of("ASOCIACION_REVOCAR_SOLICITAR")))
            .isInstanceOf(AccessDeniedException.class);

        // Solicitante original subsana correctamente
        SolicitudCambioResponse resp = solicitudService.subsanarRevocacionAsociacion(
            50L, 90L, new SubsanarRevocacionRequest("Se adjunta resolución firmada", true, hashValido),
            usuarioRegistrador, "10.0.0.1", Set.of("ASOCIACION_REVOCAR_SOLICITAR"));

        assertThat(resp.estadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(resp.rondaRevision()).isEqualTo(2);
        assertThat(resp.motivoObservacion()).isEqualTo("Falta adjuntar resolución");
        assertThat(resp.respuestaSubsanacion()).isEqualTo("Se adjunta resolución firmada");
        assertThat(resp.documentoSubsanacionHashSha256()).isEqualTo(hashValido);
        assertThat(resp.idUsuarioSubsana()).isEqualTo(usuarioRegistrador);
        assertThat(asociacionActiva.getEstadoAsociacion()).isEqualTo(EstadoAsociacion.ACTIVO);
        verify(outboxService, never()).registrarEvento(any(), any(), any(), any());
        verify(auditoria, times(1)).registrar(
            eq(usuarioRegistrador), eq("SOLICITUD_SUBSANADA"), eq("solicitud_cambio"), eq("90"), anyString(), eq("10.0.0.1"));

        // Reintento idempotente con mismo payload retorna 200 sin duplicar auditoría ni ronda
        SolicitudCambioResponse retry = solicitudService.subsanarRevocacionAsociacion(
            50L, 90L, new SubsanarRevocacionRequest("Se adjunta resolución firmada", true, hashValido),
            usuarioRegistrador, "10.0.0.1", Set.of("ASOCIACION_REVOCAR_SOLICITAR"));
        assertThat(retry.rondaRevision()).isEqualTo(2);
        verify(auditoria, times(1)).registrar(
            eq(usuarioRegistrador), eq("SOLICITUD_SUBSANADA"), eq("solicitud_cambio"), eq("90"), anyString(), anyString());

        // Intento con payload distinto estando PENDIENTE falla
        assertThatThrownBy(() -> solicitudService.subsanarRevocacionAsociacion(
            50L, 90L, new SubsanarRevocacionRequest("Otro texto"), usuarioRegistrador, "10.0.0.1",
            Set.of("ASOCIACION_REVOCAR_SOLICITAR")))
            .isInstanceOf(EstadoInvalidoException.class);
    }

    @Test
    @DisplayName("TASK-RBAC-07: Separación de validadores bloquea al observador, acepta validador distinto, protege depósitos y rechaza OBSERVADA")
    void revalidacionYAlcanceExclusivoRevocacion() {
        UUID validador2 = UUID.randomUUID();
        UUID validador3 = UUID.randomUUID();

        // Solicitud de depósito NO admite subsanación (alcance exclusivo REVOCACION_ASOCIACION)
        solicitudPendiente.setEstadoSolicitud(EstadoSolicitud.OBSERVADA);
        when(solicitudRepository.findByIdWithLock(1L)).thenReturn(Optional.of(solicitudPendiente));
        assertThatThrownBy(() -> solicitudService.subsanarRevocacionAsociacion(
            50L, 1L, new SubsanarRevocacionRequest("No aplica"), usuarioRegistrador, "10.0.0.1",
            Set.of("ASOCIACION_REVOCAR_SOLICITAR")))
            .isInstanceOf(EstadoInvalidoException.class);

        // Solicitud de revocación observada previamente por usuarioValidador y validador2
        SolicitudCambio solMultiRonda = SolicitudCambio.builder()
            .idSolicitudCambio(91L)
            .beneficiarioExpediente(asociacionActiva)
            .expediente(asociacionActiva.getExpediente())
            .idUsuarioRegistra(usuarioRegistrador)
            .idUsuarioSubsana(usuarioRegistrador)
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .datosPropuestos("{\"motivo\":\"Revocación final\"}")
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .idUsuarioObserva(validador2)
            .motivoObservacion("Última observación")
            .respuestaSubsanacion("Última subsanación")
            .rondaRevision(3)
            .validadoresObservadores("[\"" + usuarioValidador + "\",\"" + validador2 + "\"]")
            .build();

        when(solicitudRepository.findByIdWithLock(91L)).thenReturn(Optional.of(solMultiRonda));

        // Ni observador 1 ni observador 2 ni solicitante pueden aprobar
        for (UUID prohibido : List.of(usuarioRegistrador, usuarioValidador, validador2)) {
            assertThatThrownBy(() -> solicitudService.aprobar(
                91L, prohibido, "10.0.0.9", Set.of("ASOCIACION_REVOCAR_VALIDAR")))
                .isInstanceOf(AutoaprobacionException.class);
        }

        // Validador3 distinto sí puede aprobar y conserva motivoObservacion previo
        when(asociacionRepository.findByIdWithLock(50L)).thenReturn(Optional.of(asociacionActiva));
        when(solicitudRepository.save(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));
        when(asociacionRepository.save(any(BeneficiarioExpediente.class))).thenAnswer(inv -> inv.getArgument(0));

        SolicitudCambioResponse aprobada = solicitudService.aprobar(
            91L, validador3, "10.0.0.10", Set.of("ASOCIACION_REVOCAR_VALIDAR"));
        assertThat(aprobada.estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        assertThat(aprobada.idUsuarioValida()).isEqualTo(validador3);
        assertThat(aprobada.motivoObservacion()).isEqualTo("Última observación");
        assertThat(asociacionActiva.getEstadoAsociacion()).isEqualTo(EstadoAsociacion.REVOCADO);

        // Terminal APROBADA no admite subsanación
        assertThatThrownBy(() -> solicitudService.subsanarRevocacionAsociacion(
            50L, 91L, new SubsanarRevocacionRequest("Reabrir"), usuarioRegistrador, "10.0.0.1",
            Set.of("ASOCIACION_REVOCAR_SOLICITAR")))
            .isInstanceOf(EstadoInvalidoException.class);
    }

    @Test
    @DisplayName("TASK-RBAC-07: Rechazo desde OBSERVADA conserva motivo de observación, no revoca asociación e historial lee auditoría")
    void rechazarDesdeObservadaYConsultarActuaciones() {
        SolicitudCambio solObservada = SolicitudCambio.builder()
            .idSolicitudCambio(92L)
            .beneficiarioExpediente(asociacionActiva)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .datosPropuestos("{\"motivo\":\"Motivo inicial\"}")
            .estadoSolicitud(EstadoSolicitud.OBSERVADA)
            .idUsuarioObserva(usuarioValidador)
            .motivoObservacion("Falta documento")
            .build();
        when(solicitudRepository.findByIdWithLock(92L)).thenReturn(Optional.of(solObservada));
        when(solicitudRepository.save(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));

        SolicitudCambioResponse rechazada = solicitudService.rechazar(
            92L, "Desistimiento del pedido", usuarioValidador, "10.0.0.4", Set.of("ASOCIACION_REVOCAR_VALIDAR"));

        assertThat(rechazada.estadoSolicitud()).isEqualTo(EstadoSolicitud.RECHAZADA);
        assertThat(rechazada.motivoObservacion()).isEqualTo("Falta documento");
        assertThat(rechazada.motivoResolucion()).isEqualTo("Desistimiento del pedido");
        assertThat(asociacionActiva.getEstadoAsociacion()).isEqualTo(EstadoAsociacion.ACTIVO);
        verify(outboxService, never()).registrarEvento(any(), any(), any(), any());

        when(solicitudRepository.findById(92L)).thenReturn(Optional.of(solObservada));
        when(auditoriaRepository.findByEntidadAndIdEntidadOrderByFechaOperacionAscIdAuditoriaAsc("solicitud_cambio", "92"))
            .thenReturn(List.of(
                AuditoriaJudicial.builder()
                    .idAuditoria(10L)
                    .idUsuario(usuarioRegistrador)
                    .accion("SOLICITUD_REGISTRADA")
                    .entidad("solicitud_cambio")
                    .idEntidad("92")
                    .fechaOperacion(Instant.now().minusSeconds(60))
                    .detalle("{\"tipoActuacion\":\"REGISTRO\",\"estadoNuevo\":\"PENDIENTE\",\"rondaRevision\":1}")
                    .build(),
                AuditoriaJudicial.builder()
                    .idAuditoria(11L)
                    .idUsuario(usuarioValidador)
                    .accion("SOLICITUD_OBSERVADA")
                    .entidad("solicitud_cambio")
                    .idEntidad("92")
                    .fechaOperacion(Instant.now().minusSeconds(30))
                    .detalle("{\"tipoActuacion\":\"OBSERVACION\",\"estadoAnterior\":\"PENDIENTE\",\"estadoNuevo\":\"OBSERVADA\",\"motivoObservacion\":\"Falta documento\",\"rondaRevision\":1}")
                    .build()
            ));

        List<SolicitudActuacionResponse> actuaciones = solicitudService.historialActuaciones(
            92L, Set.of("ASOCIACION_CONSULTAR"));
        assertThat(actuaciones).hasSize(2);
        assertThat(actuaciones.get(1).motivoObservacion()).isEqualTo("Falta documento");
    }

    @Test
    @DisplayName("H2: Historial actuaciones soporta clave canónica motivoObservacion y clave histórica motivo")
    void historialActuaciones_soportaLecturaToleranteClaveCanonicaYHistorica() {
        SolicitudCambio sol = SolicitudCambio.builder()
            .idSolicitudCambio(93L)
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .estadoSolicitud(EstadoSolicitud.OBSERVADA)
            .build();
        when(solicitudRepository.findById(93L)).thenReturn(Optional.of(sol));
        when(auditoriaRepository.findByEntidadAndIdEntidadOrderByFechaOperacionAscIdAuditoriaAsc("solicitud_cambio", "93"))
            .thenReturn(List.of(
                AuditoriaJudicial.builder()
                    .idAuditoria(20L)
                    .idUsuario(usuarioValidador)
                    .accion("SOLICITUD_OBSERVADA")
                    .entidad("solicitud_cambio")
                    .idEntidad("93")
                    .fechaOperacion(Instant.now().minusSeconds(50))
                    .detalle("{\"tipoActuacion\":\"OBSERVACION\",\"estadoNuevo\":\"OBSERVADA\",\"motivoObservacion\":\"Observación canónica\",\"rondaRevision\":1}")
                    .build(),
                AuditoriaJudicial.builder()
                    .idAuditoria(21L)
                    .idUsuario(usuarioValidador)
                    .accion("SOLICITUD_OBSERVADA")
                    .entidad("solicitud_cambio")
                    .idEntidad("93")
                    .fechaOperacion(Instant.now().minusSeconds(20))
                    .detalle("{\"motivo\":\"Observación legacy histórica\"}")
                    .build()
            ));

        List<SolicitudActuacionResponse> actuaciones = solicitudService.historialActuaciones(
            93L, Set.of("ASOCIACION_CONSULTAR"));
        assertThat(actuaciones).hasSize(2);
        assertThat(actuaciones.get(0).motivoObservacion()).isEqualTo("Observación canónica");
        assertThat(actuaciones.get(1).motivoObservacion()).isEqualTo("Observación legacy histórica");
    }

    @Test
    @DisplayName("H3: Normalización SHA-256 e idempotencia case-insensitive con validación estricta")
    void subsanarRevocacion_h3_normalizacionSha256EIdempotenciaCaseInsensitive() {
        String baseHexLower = "a1b2c3d4e5f67890a1b2c3d4e5f67890a1b2c3d4e5f67890a1b2c3d4e5f67890";
        String baseHexUpper = "A1B2C3D4E5F67890A1B2C3D4E5F67890A1B2C3D4E5F67890A1B2C3D4E5F67890";
        String baseHexMixed = "A1b2C3d4E5f67890a1B2c3D4e5F67890A1b2C3d4E5f67890a1B2c3D4e5F67890";
        String hashDiferente = "f".repeat(64);

        SolicitudCambio sol = SolicitudCambio.builder()
            .idSolicitudCambio(94L)
            .beneficiarioExpediente(asociacionActiva)
            .expediente(asociacionActiva.getExpediente())
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .datosPropuestos("{\"motivo\":\"Mandato revocado\"}")
            .estadoSolicitud(EstadoSolicitud.OBSERVADA)
            .idUsuarioValida(usuarioValidador)
            .idUsuarioObserva(usuarioValidador)
            .motivoObservacion("Subsanar documento")
            .build();

        when(solicitudRepository.findByIdWithLock(94L)).thenReturn(Optional.of(sol));
        when(asociacionRepository.findByIdWithLock(50L)).thenReturn(Optional.of(asociacionActiva));
        when(solicitudRepository.save(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));

        // 5. Hash inválido: no hexadecimal o longitud incorrecta lanza IllegalArgumentException
        assertThatThrownBy(() -> solicitudService.subsanarRevocacionAsociacion(
            50L, 94L, new SubsanarRevocacionRequest("Respuesta", true, "not-a-valid-sha256"),
            usuarioRegistrador, "10.0.0.1", Set.of("ASOCIACION_REVOCAR_SOLICITAR")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("64 caracteres hexadecimales");

        assertThatThrownBy(() -> solicitudService.subsanarRevocacionAsociacion(
            50L, 94L, new SubsanarRevocacionRequest("Respuesta", true, "a".repeat(63)),
            usuarioRegistrador, "10.0.0.1", Set.of("ASOCIACION_REVOCAR_SOLICITAR")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("64 caracteres hexadecimales");

        assertThatThrownBy(() -> solicitudService.subsanarRevocacionAsociacion(
            50L, 94L, new SubsanarRevocacionRequest("Respuesta", true, "z".repeat(64)),
            usuarioRegistrador, "10.0.0.1", Set.of("ASOCIACION_REVOCAR_SOLICITAR")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("64 caracteres hexadecimales");

        // 1. Subsanación inicial con hash en minúsculas -> persiste normalizado en minúsculas
        SolicitudCambioResponse inicial = solicitudService.subsanarRevocacionAsociacion(
            50L, 94L, new SubsanarRevocacionRequest("Respuesta subsanación", true, baseHexLower),
            usuarioRegistrador, "10.0.0.1", Set.of("ASOCIACION_REVOCAR_SOLICITAR"));

        assertThat(inicial.estadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(inicial.documentoSubsanacionHashSha256()).isEqualTo(baseHexLower);
        assertThat(sol.getDocumentoSubsanacionHashSha256()).isEqualTo(baseHexLower);
        verify(auditoria, times(1)).registrar(
            eq(usuarioRegistrador), eq("SOLICITUD_SUBSANADA"), eq("solicitud_cambio"), eq("94"), anyString(), anyString());

        // 6 & 2. Reintento idéntico pero con hash en MAYÚSCULAS -> idempotente exitoso
        SolicitudCambioResponse retryUpper = solicitudService.subsanarRevocacionAsociacion(
            50L, 94L, new SubsanarRevocacionRequest("Respuesta subsanación", true, baseHexUpper),
            usuarioRegistrador, "10.0.0.1", Set.of("ASOCIACION_REVOCAR_SOLICITAR"));
        assertThat(retryUpper.idSolicitudCambio()).isEqualTo(94L);
        assertThat(retryUpper.rondaRevision()).isEqualTo(inicial.rondaRevision());
        verify(auditoria, times(1)).registrar(
            eq(usuarioRegistrador), eq("SOLICITUD_SUBSANADA"), eq("solicitud_cambio"), eq("94"), anyString(), anyString());

        // 3. Reintento idéntico con combinación de mayúsculas y minúsculas -> idempotente exitoso
        SolicitudCambioResponse retryMixed = solicitudService.subsanarRevocacionAsociacion(
            50L, 94L, new SubsanarRevocacionRequest("Respuesta subsanación", true, baseHexMixed),
            usuarioRegistrador, "10.0.0.1", Set.of("ASOCIACION_REVOCAR_SOLICITAR"));
        assertThat(retryMixed.idSolicitudCambio()).isEqualTo(94L);
        verify(auditoria, times(1)).registrar(
            eq(usuarioRegistrador), eq("SOLICITUD_SUBSANADA"), eq("solicitud_cambio"), eq("94"), anyString(), anyString());

        // 1b. Reintento idéntico en minúsculas -> idempotente exitoso
        SolicitudCambioResponse retryLower = solicitudService.subsanarRevocacionAsociacion(
            50L, 94L, new SubsanarRevocacionRequest("Respuesta subsanación", true, baseHexLower),
            usuarioRegistrador, "10.0.0.1", Set.of("ASOCIACION_REVOCAR_SOLICITAR"));
        assertThat(retryLower.idSolicitudCambio()).isEqualTo(94L);
        verify(auditoria, times(1)).registrar(
            eq(usuarioRegistrador), eq("SOLICITUD_SUBSANADA"), eq("solicitud_cambio"), eq("94"), anyString(), anyString());

        // 4. Reintento con hash diferente -> lanza EstadoInvalidoException y no altera subsanación previa
        assertThatThrownBy(() -> solicitudService.subsanarRevocacionAsociacion(
            50L, 94L, new SubsanarRevocacionRequest("Respuesta subsanación", true, hashDiferente),
            usuarioRegistrador, "10.0.0.1", Set.of("ASOCIACION_REVOCAR_SOLICITAR")))
            .isInstanceOf(EstadoInvalidoException.class);

        assertThat(sol.getDocumentoSubsanacionHashSha256()).isEqualTo(baseHexLower);
    }

    // ── Validación de solicitudes de depósito por TipoCambio (TASK-JUD-DEP-03) ──

    @Test
    @DisplayName("TASK-JUD-DEP-03: ALTA_DEPOSITO válida normaliza moneda, valida expediente/beneficiario y persiste sin idDeposito")
    void registrarAltaDeposito_valida_persisteCanonico() throws Exception {
        Expediente exp = asociacionActiva.getExpediente();
        Beneficiario benef = asociacionActiva.getBeneficiario();
        String propuesta = """
            {
              "idExpediente": 20,
              "idBeneficiario": 10,
              "numeroDeposito": "DEP-2026-0999",
              "depositante": "Consignante Perú S.A.",
              "monto": 1500.50,
              "fechaEmision": "2026-11-26T10:00:00Z",
              "organoJurisdiccional": "1er Juzgado de Familia",
              "secretario": "Dr. Sánchez",
              "demandante": "Ana Rojas",
              "demandado": "Consignante Perú S.A.",
              "motivoDeposito": "Pensión alimenticia"
            }
            """;

        RegistrarSolicitudCambioRequest req = new RegistrarSolicitudCambioRequest(
            null, 20L, TipoCambio.ALTA_DEPOSITO, null, propuesta, "A".repeat(64)
        );

        when(expedienteRepository.findById(20L)).thenReturn(Optional.of(exp));
        when(depositoRepository.findByNumeroDeposito("DEP-2026-0999")).thenReturn(Optional.empty());
        when(beneficiarioRepository.findById(10L)).thenReturn(Optional.of(benef));
        when(asociacionRepository.findAsociacionVigenteParaConsulta(
            eq(20L), eq(10L), eq(EstadoAsociacion.ACTIVO), any(Instant.class)))
            .thenReturn(Optional.of(asociacionActiva));
        when(solicitudRepository.saveAndFlush(any(SolicitudCambio.class))).thenAnswer(inv -> {
            SolicitudCambio s = inv.getArgument(0);
            s.setIdSolicitudCambio(200L);
            return s;
        });

        SolicitudCambioResponse resp = solicitudService.registrar(req, usuarioRegistrador, "10.0.0.1");

        assertThat(resp.idSolicitudCambio()).isEqualTo(200L);
        assertThat(resp.idDeposito()).isNull();
        assertThat(resp.idExpediente()).isEqualTo(20L);
        assertThat(resp.tipoCambio()).isEqualTo(TipoCambio.ALTA_DEPOSITO);
        assertThat(resp.estadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);

        ArgumentCaptor<SolicitudCambio> captor = ArgumentCaptor.forClass(SolicitudCambio.class);
        verify(solicitudRepository).saveAndFlush(captor.capture());
        SolicitudCambio guardada = captor.getValue();
        assertThat(guardada.getDatosAnteriores()).isNull();
        assertThat(guardada.getDocumentoHashSha256()).isEqualTo("a".repeat(64));
        JsonNode json = objectMapper.readTree(guardada.getDatosPropuestos());
        assertThat(json.get("accion").asText()).isEqualTo("ALTA_DEPOSITO");
        assertThat(json.get("moneda").asText()).isEqualTo("PEN");
        assertThat(json.get("monto").decimalValue()).isEqualByComparingTo("1500.50");
    }

    @Test
    @DisplayName("TASK-JUD-DEP-03: ALTA_DEPOSITO rechaza objetivo contradictorio, beneficiario sin asociación y duplicado de número")
    void registrarAltaDeposito_rechazaObjetivosContradictoriosYBeneficiarioInactivo() {
        Expediente exp = asociacionActiva.getExpediente();
        String propuestaBase = """
            {
              "numeroDeposito": "DEP-2026-0999",
              "depositante": "Consignante",
              "monto": 500.00,
              "fechaEmision": "2026-11-26T10:00:00Z",
              "organoJurisdiccional": "Juzgado",
              "secretario": "Sec",
              "demandante": "Dem",
              "demandado": "Ddo"
            }
            """;

        // 1. idDeposito presente en ALTA_DEPOSITO
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(100L, 20L, TipoCambio.ALTA_DEPOSITO, null, propuestaBase, null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class);

        // 2. idExpediente nulo en ALTA_DEPOSITO
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(null, null, TipoCambio.ALTA_DEPOSITO, null, propuestaBase, null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class);

        // 3. idRelacion presente en ALTA_DEPOSITO
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(null, 20L, 50L, TipoCambio.ALTA_DEPOSITO, null, propuestaBase, null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class);

        // 4. datosAnteriores presentes en ALTA_DEPOSITO
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(null, 20L, TipoCambio.ALTA_DEPOSITO, "{\"x\":1}", propuestaBase, null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class);

        // 5. Expediente inexistente -> 404
        when(expedienteRepository.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(null, 404L, TipoCambio.ALTA_DEPOSITO, null, propuestaBase, null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(ExpedienteNotFoundException.class);

        // 6. Número de depósito ya existente -> 409 SolicitudDuplicadaException
        when(expedienteRepository.findById(20L)).thenReturn(Optional.of(exp));
        when(depositoRepository.findByNumeroDeposito("DEP-2026-0999"))
            .thenReturn(Optional.of(DepositoJudicial.builder().idDeposito(100L).build()));
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(null, 20L, TipoCambio.ALTA_DEPOSITO, null, propuestaBase, null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(SolicitudDuplicadaException.class);

        // 7. Beneficiario sin asociación activa -> AsociacionNoActivaException
        String conBenef = """
            {
              "idBeneficiario": 10,
              "numeroDeposito": "DEP-2026-1000",
              "depositante": "Consignante",
              "monto": 500.00,
              "fechaEmision": "2026-11-26T10:00:00Z",
              "organoJurisdiccional": "Juzgado",
              "secretario": "Sec",
              "demandante": "Dem",
              "demandado": "Ddo"
            }
            """;
        when(depositoRepository.findByNumeroDeposito("DEP-2026-1000")).thenReturn(Optional.empty());
        when(beneficiarioRepository.findById(10L)).thenReturn(Optional.of(asociacionActiva.getBeneficiario()));
        when(asociacionRepository.findAsociacionVigenteParaConsulta(
            eq(20L), eq(10L), eq(EstadoAsociacion.ACTIVO), any(Instant.class)))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(null, 20L, TipoCambio.ALTA_DEPOSITO, null, conBenef, null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(AsociacionNoActivaException.class);
    }

    @Test
    @DisplayName("TASK-JUD-DEP-03: Rechaza JSON inválido, campos desconocidos, claves duplicadas y conversiones/precisión inseguras")
    void registrarDeposito_rechazaEstructurasInvalidasYConversionesSilenciosas() {
        Expediente exp = asociacionActiva.getExpediente();
        DepositoJudicial dep = DepositoJudicial.builder()
            .idDeposito(100L)
            .expediente(exp)
            .numeroDeposito("DEP-2026-0100")
            .depositante("Consignante")
            .moneda("PEN")
            .monto(new BigDecimal("1500.00"))
            .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
            .build();

        when(depositoRepository.findByIdWithLock(100L)).thenReturn(Optional.of(dep));

        List<String> payloadsInvalidosModificacion = List.of(
            "texto plano no json",
            "[1,2,3]",
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\"}", // falta motivoCambio
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\",\"campoDesconocido\":1}",
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\",\"idBeneficiario\":5}",
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\",\"monto\":1500.00}",
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\",\"moneda\":\"PEN\"}",
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\",\"depositante\":\"Consignante\"}",
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\",\"numeroDeposito\":\"DEP-2026-0100\"}",
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\",\"fechaEmision\":\"2026-11-26T10:00:00Z\"}",
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\",\"idExpediente\":20}",
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\",\"estadoDeposito\":\"DISPONIBLE_COBRO\"}",
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\",\"esVigente\":true}",
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\",\"idVersion\":1}",
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\",\"idDeposito\":100}",
            "{\"organoJurisdiccional\":123,\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\"}", // número->texto silencioso
            "{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\",\"motivoCambio\":\"M2\"}", // clave duplicada
            "{\"accion\":\"ANULACION_DEPOSITO\",\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"M\"}"
        );

        for (String payload : payloadsInvalidosModificacion) {
            assertThatThrownBy(() -> solicitudService.registrar(
                new RegistrarSolicitudCambioRequest(100L, null, TipoCambio.MODIFICACION_DEPOSITO, null, payload, null),
                usuarioRegistrador, "127.0.0.1"))
                .as("Payload inválido debe rechazarse: %s", payload)
                .isInstanceOf(IllegalArgumentException.class);
        }

        // Validaciones de conversión/precisión de monto en ALTA_DEPOSITO
        when(expedienteRepository.findById(20L)).thenReturn(Optional.of(exp));
        for (String payloadAltaInvalido : List.of(
            "{\"numeroDeposito\":\"DEP-1\",\"depositante\":\"Dep\",\"monto\":\"1500.00\",\"fechaEmision\":\"2026-11-26T10:00:00Z\",\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\"}",
            "{\"numeroDeposito\":\"DEP-1\",\"depositante\":\"Dep\",\"monto\":1500.123,\"fechaEmision\":\"2026-11-26T10:00:00Z\",\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\"}",
            "{\"numeroDeposito\":\"DEP-1\",\"depositante\":\"Dep\",\"monto\":0,\"fechaEmision\":\"2026-11-26T10:00:00Z\",\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\"}",
            "{\"numeroDeposito\":\"DEP-1\",\"depositante\":\"Dep\",\"monto\":10000000000.00,\"fechaEmision\":\"2026-11-26T10:00:00Z\",\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\"}"
        )) {
            assertThatThrownBy(() -> solicitudService.registrar(
                new RegistrarSolicitudCambioRequest(null, 20L, TipoCambio.ALTA_DEPOSITO, null, payloadAltaInvalido, null),
                usuarioRegistrador, "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class);
        }

        // Hash SHA-256 inválido en solicitud de depósito
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(100L, null, TipoCambio.ANULACION_DEPOSITO, null, "{\"motivo\":\"Error\"}", "no-hex"),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class);

        verify(solicitudRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("TASK-JUD-DEP-03: MODIFICACION y ANULACION validan snapshot, deposito terminal, objetivo y duplicidad abierta")
    void registrarMutacionDeposito_validaSnapshotTerminalYDuplicidad() throws Exception {
        Expediente exp = asociacionActiva.getExpediente();
        DepositoJudicial dep = DepositoJudicial.builder()
            .idDeposito(100L)
            .expediente(exp)
            .numeroDeposito("DEP-2026-0100")
            .depositante("Consignante")
            .moneda("PEN")
            .monto(new BigDecimal("1500.00"))
            .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
            .build();
        DepositoVersion version = DepositoVersion.builder()
            .idVersion(50L)
            .deposito(dep)
            .organoJurisdiccional("1er Juzgado")
            .secretario("Sec")
            .demandante("Ana")
            .demandado("Consignante")
            .esVigente(true)
            .build();

        // 1. ANULACION sin idDeposito -> IllegalArgumentException
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(null, 20L, TipoCambio.ANULACION_DEPOSITO, null, "{\"motivo\":\"Error\"}", null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class);

        // 2. Depósito inexistente -> 404
        when(depositoRepository.findByIdWithLock(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(404L, null, TipoCambio.ANULACION_DEPOSITO, null, "{\"motivo\":\"Error\"}", null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(DepositoNotFoundException.class);

        // 3. idExpediente contradictorio -> IllegalArgumentException
        when(depositoRepository.findByIdWithLock(100L)).thenReturn(Optional.of(dep));
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(100L, 999L, TipoCambio.ANULACION_DEPOSITO, null, "{\"motivo\":\"Error\"}", null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class);

        // 4. Depósito terminal -> EstadoInvalidoException (422)
        dep.setEstadoDeposito(EstadoDeposito.ANULADO);
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(100L, null, TipoCambio.ANULACION_DEPOSITO, null, "{\"motivo\":\"Error\"}", null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(EstadoInvalidoException.class);

        // 5. Duplicada abierta previa -> SolicitudDuplicadaException (409)
        dep.setEstadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO);
        when(solicitudRepository.existsByDeposito_IdDepositoAndTipoCambioInAndEstadoSolicitudIn(
            eq(100L), anyCollection(), anyCollection())).thenReturn(true);
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(100L, null, TipoCambio.ANULACION_DEPOSITO, null, "{\"motivo\":\"Duplicado\"}", null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(SolicitudDuplicadaException.class);

        // 6. Estado inválido en ANULACION_DEPOSITO -> IllegalArgumentException
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(100L, null, TipoCambio.ANULACION_DEPOSITO, null,
                "{\"estadoDeposito\":\"DISPONIBLE_COBRO\",\"motivo\":\"No permitido\"}", null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class);

        // 7. ANULACION válida genera snapshot server-side de datosAnteriores y deriva expediente
        when(solicitudRepository.existsByDeposito_IdDepositoAndTipoCambioInAndEstadoSolicitudIn(
            eq(100L), anyCollection(), anyCollection())).thenReturn(false);
        when(versionRepository.findVersionVigente(100L)).thenReturn(Optional.of(version));
        when(solicitudRepository.saveAndFlush(any(SolicitudCambio.class))).thenAnswer(inv -> {
            SolicitudCambio s = inv.getArgument(0);
            s.setIdSolicitudCambio(201L);
            return s;
        });

        SolicitudCambioResponse resp = solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(100L, null, TipoCambio.ANULACION_DEPOSITO, null, "{\"motivo\":\"Duplicidad material\"}", null),
            usuarioRegistrador, "127.0.0.1");

        assertThat(resp.idSolicitudCambio()).isEqualTo(201L);
        assertThat(resp.idExpediente()).isEqualTo(20L);
        ArgumentCaptor<SolicitudCambio> captor = ArgumentCaptor.forClass(SolicitudCambio.class);
        verify(solicitudRepository).saveAndFlush(captor.capture());
        JsonNode anterior = objectMapper.readTree(captor.getValue().getDatosAnteriores());
        assertThat(anterior.get("idVersionVigente").asLong()).isEqualTo(50L);
        assertThat(anterior.get("estadoDeposito").asText()).isEqualTo("PENDIENTE_PROVEIDO");

        // 8. Race DB uq_solicitud_deposito_abierta -> SolicitudDuplicadaException
        when(solicitudRepository.saveAndFlush(any(SolicitudCambio.class)))
            .thenThrow(new DataIntegrityViolationException("duplicate key value violates unique constraint \"uq_solicitud_deposito_abierta\""));
        assertThatThrownBy(() -> solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(100L, null, TipoCambio.ANULACION_DEPOSITO, null, "{\"motivo\":\"Carrera\"}", null),
            usuarioRegistrador, "127.0.0.1"))
            .isInstanceOf(SolicitudDuplicadaException.class);

        // 9. Compatibilidad conservada con REVOCACION_ASOCIACION vía registrar(...)
        when(asociacionRepository.findByIdWithLock(50L)).thenReturn(Optional.of(asociacionActiva));
        when(solicitudRepository.existsByBeneficiarioExpediente_IdRelacionAndTipoCambioAndEstadoSolicitudIn(
            eq(50L), eq(TipoCambio.REVOCACION_ASOCIACION), anyList())).thenReturn(false);
        when(solicitudRepository.save(any(SolicitudCambio.class))).thenAnswer(inv -> {
            SolicitudCambio s = inv.getArgument(0);
            s.setIdSolicitudCambio(202L);
            return s;
        });
        SolicitudCambioResponse revResp = solicitudService.registrar(
            new RegistrarSolicitudCambioRequest(null, null, 50L, TipoCambio.REVOCACION_ASOCIACION, null, "{\"motivo\":\"Cese\"}", null),
            usuarioRegistrador, "127.0.0.1");
        assertThat(revResp.idSolicitudCambio()).isEqualTo(202L);
        assertThat(revResp.tipoCambio()).isEqualTo(TipoCambio.REVOCACION_ASOCIACION);
    }

    // ── Aprobación transaccional de ALTA_DEPOSITO (TASK-JUD-DEP-04) ──────────

    @Test
    @DisplayName("TASK-JUD-DEP-04: Aprobar ALTA_DEPOSITO materializa depósito, versión vigente, historial, vínculo, 2 auditorías y 2 Outbox")
    void aprobarAltaDeposito_valida_materializaDepositoVersionHistorialAuditoriaYOutbox() throws Exception {
        Expediente exp = asociacionActiva.getExpediente();
        Beneficiario benef = asociacionActiva.getBeneficiario();
        UUID proveidoUuid = UUID.fromString("12345678-1234-4123-8123-1234567890ab");
        String proveidoHash = "F1E2D3C4B5A60987".repeat(4);
        String datosCanonicos = """
            {
              "accion": "ALTA_DEPOSITO",
              "idExpediente": 20,
              "idBeneficiario": 10,
              "numeroDeposito": "DEP-2026-ALTA-100",
              "depositante": "Consignante Perú S.A.",
              "moneda": "PEN",
              "monto": 3450.75,
              "fechaEmision": "2026-11-26T08:30:00Z",
              "organoJurisdiccional": "1er Juzgado de Familia",
              "secretario": "Dr. Mendoza",
              "demandante": "Ana Rojas",
              "demandado": "Consignante Perú S.A.",
              "motivoDeposito": "Pensión alimenticia mensual",
              "proveidoArchivoUuid": "%s",
              "proveidoHashSha256": "%s"
            }
            """.formatted(proveidoUuid, proveidoHash);

        SolicitudCambio altaPendiente = SolicitudCambio.builder()
            .idSolicitudCambio(300L)
            .expediente(exp)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.ALTA_DEPOSITO)
            .datosPropuestos(datosCanonicos)
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();

        when(solicitudRepository.findByIdWithLock(300L)).thenReturn(Optional.of(altaPendiente));
        when(expedienteRepository.findById(20L)).thenReturn(Optional.of(exp));
        when(beneficiarioRepository.findById(10L)).thenReturn(Optional.of(benef));
        when(asociacionRepository.findIdAsociacionVigenteParaConsulta(
            eq(20L), eq(10L), eq(EstadoAsociacion.ACTIVO), any(Instant.class)))
            .thenReturn(Optional.of(50L));
        when(asociacionRepository.findByIdWithLock(50L)).thenReturn(Optional.of(asociacionActiva));
        when(depositoRepository.findByNumeroDeposito("DEP-2026-ALTA-100")).thenReturn(Optional.empty());
        when(depositoRepository.saveAndFlush(any(DepositoJudicial.class))).thenAnswer(inv -> {
            DepositoJudicial d = inv.getArgument(0);
            d.setIdDeposito(700L);
            return d;
        });
        when(versionRepository.save(any(DepositoVersion.class))).thenAnswer(inv -> inv.getArgument(0));
        when(historialRepository.save(any(HistorialDeposito.class))).thenAnswer(inv -> inv.getArgument(0));
        when(solicitudRepository.saveAndFlush(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));

        SolicitudCambioResponse resp = solicitudService.aprobar(
            300L, usuarioValidador, "10.10.0.5", Set.of("DEPOSITO_VALIDAR"));

        assertThat(resp.idSolicitudCambio()).isEqualTo(300L);
        assertThat(resp.estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        assertThat(resp.idUsuarioValida()).isEqualTo(usuarioValidador);
        assertThat(resp.idDeposito()).isEqualTo(700L);
        assertThat(altaPendiente.getDeposito()).isNotNull();
        assertThat(altaPendiente.getDeposito().getIdDeposito()).isEqualTo(700L);

        ArgumentCaptor<DepositoJudicial> depCaptor = ArgumentCaptor.forClass(DepositoJudicial.class);
        verify(depositoRepository).saveAndFlush(depCaptor.capture());
        DepositoJudicial dep = depCaptor.getValue();
        assertThat(dep.getExpediente()).isEqualTo(exp);
        assertThat(dep.getBeneficiario()).isEqualTo(benef);
        assertThat(dep.getNumeroDeposito()).isEqualTo("DEP-2026-ALTA-100");
        assertThat(dep.getDepositante()).isEqualTo("Consignante Perú S.A.");
        assertThat(dep.getMoneda()).isEqualTo("PEN");
        assertThat(dep.getMonto()).isEqualByComparingTo("3450.75");
        assertThat(dep.getEstadoDeposito()).isEqualTo(EstadoDeposito.PENDIENTE_PROVEIDO);
        assertThat(dep.getFechaEmision()).isEqualTo(Instant.parse("2026-11-26T08:30:00Z"));

        ArgumentCaptor<DepositoVersion> verCaptor = ArgumentCaptor.forClass(DepositoVersion.class);
        verify(versionRepository).save(verCaptor.capture());
        DepositoVersion ver = verCaptor.getValue();
        assertThat(ver.isEsVigente()).isTrue();
        assertThat(ver.getDeposito()).isEqualTo(dep);
        assertThat(ver.getNumeroDeposito()).isEqualTo("DEP-2026-ALTA-100");
        assertThat(ver.getDepositante()).isEqualTo("Consignante Perú S.A.");
        assertThat(ver.getMoneda()).isEqualTo("PEN");
        assertThat(ver.getMonto()).isEqualByComparingTo("3450.75");
        assertThat(ver.getOrganoJurisdiccional()).isEqualTo("1er Juzgado de Familia");
        assertThat(ver.getSecretario()).isEqualTo("Dr. Mendoza");
        assertThat(ver.getDemandante()).isEqualTo("Ana Rojas");
        assertThat(ver.getDemandado()).isEqualTo("Consignante Perú S.A.");
        assertThat(ver.getMotivoDeposito()).isEqualTo("Pensión alimenticia mensual");
        assertThat(ver.getProveidoArchivoUuid()).isEqualTo(proveidoUuid);
        assertThat(ver.getProveidoHashSha256()).isEqualTo(proveidoHash.toLowerCase());

        ArgumentCaptor<HistorialDeposito> histCaptor = ArgumentCaptor.forClass(HistorialDeposito.class);
        verify(historialRepository).save(histCaptor.capture());
        HistorialDeposito hist = histCaptor.getValue();
        assertThat(hist.getDeposito()).isEqualTo(dep);
        assertThat(hist.getIdUsuario()).isEqualTo(usuarioValidador);
        assertThat(hist.getIdSolicitudCambio()).isEqualTo(300L);
        assertThat(hist.getEstadoAnterior()).isNull();
        assertThat(hist.getEstadoNuevo()).isEqualTo("PENDIENTE_PROVEIDO");
        assertThat(hist.getObservacion()).contains("300");

        InOrder locks = inOrder(solicitudRepository, asociacionRepository, depositoRepository, versionRepository, historialRepository);
        locks.verify(solicitudRepository).findByIdWithLock(300L);
        locks.verify(asociacionRepository).findByIdWithLock(50L);
        locks.verify(depositoRepository).saveAndFlush(any(DepositoJudicial.class));
        locks.verify(versionRepository).save(any(DepositoVersion.class));
        locks.verify(historialRepository).save(any(HistorialDeposito.class));
        locks.verify(solicitudRepository).saveAndFlush(altaPendiente);

        ArgumentCaptor<String> auditDetDep = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> auditDetSol = ArgumentCaptor.forClass(String.class);
        verify(auditoria).registrar(eq(usuarioValidador), eq("DEPOSITO_REGISTRADO"), eq("deposito_judicial"), eq("700"), auditDetDep.capture(), eq("10.10.0.5"));
        verify(auditoria).registrar(eq(usuarioValidador), eq("SOLICITUD_APROBADA"), eq("solicitud_cambio"), eq("300"), auditDetSol.capture(), eq("10.10.0.5"));

        JsonNode depAuditJson = objectMapper.readTree(auditDetDep.getValue());
        assertThat(depAuditJson.get("idDeposito").asLong()).isEqualTo(700L);
        assertThat(depAuditJson.get("estado").asText()).isEqualTo("PENDIENTE_PROVEIDO");
        assertThat(depAuditJson.get("idSolicitudCambio").asLong()).isEqualTo(300L);
        assertThat(depAuditJson.has("dni")).isFalse();

        ArgumentCaptor<String> outboxDepPayload = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> outboxSolPayload = ArgumentCaptor.forClass(String.class);
        verify(outboxService).registrarEvento(eq("DEPOSITO_REGISTRADO"), eq("deposito_judicial"), eq("700"), outboxDepPayload.capture());
        verify(outboxService).registrarEvento(eq("SOLICITUD_APROBADA"), eq("solicitud_cambio"), eq("300"), outboxSolPayload.capture());

        JsonNode depOutbox = objectMapper.readTree(outboxDepPayload.getValue());
        assertThat(depOutbox.get("idDeposito").asLong()).isEqualTo(700L);
        assertThat(depOutbox.get("numero").asText()).isEqualTo("DEP-2026-ALTA-100");
        assertThat(depOutbox.get("monto").decimalValue()).isEqualByComparingTo("3450.75");
        assertThat(depOutbox.get("moneda").asText()).isEqualTo("PEN");
        assertThat(depOutbox.get("estado").asText()).isEqualTo("PENDIENTE_PROVEIDO");

        JsonNode solOutbox = objectMapper.readTree(outboxSolPayload.getValue());
        assertThat(solOutbox.get("idSolicitud").asLong()).isEqualTo(300L);
        assertThat(solOutbox.get("idDeposito").asLong()).isEqualTo(700L);
        assertThat(solOutbox.get("tipo").asText()).isEqualTo("ALTA_DEPOSITO");
    }

    @Test
    @DisplayName("TASK-JUD-DEP-04: ALTA_DEPOSITO valida cuatro ojos, estados no PENDIENTE, asociación inactiva e idempotencia")
    void aprobarAltaDeposito_cuatroOjosEstadosAsociacionEIdempotencia() {
        Expediente exp = asociacionActiva.getExpediente();
        UUID validadorObservador = UUID.randomUUID();
        String datosCanonicos = """
            {
              "idBeneficiario": 10,
              "numeroDeposito": "DEP-2026-ALTA-101",
              "depositante": "Consignante",
              "monto": 900.00,
              "fechaEmision": "2026-11-26T09:00:00Z",
              "organoJurisdiccional": "Juzgado",
              "secretario": "Sec",
              "demandante": "Dem",
              "demandado": "Ddo"
            }
            """;

        SolicitudCambio sol = SolicitudCambio.builder()
            .idSolicitudCambio(301L)
            .expediente(exp)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.ALTA_DEPOSITO)
            .datosPropuestos(datosCanonicos)
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();
        when(solicitudRepository.findByIdWithLock(301L)).thenReturn(Optional.of(sol));

        // 1. Solicitante intenta aprobar -> AutoaprobacionException
        assertThatThrownBy(() -> solicitudService.aprobar(301L, usuarioRegistrador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(AutoaprobacionException.class);

        // 2. Estado OBSERVADA -> EstadoInvalidoException sin crear depósito
        sol.setEstadoSolicitud(EstadoSolicitud.OBSERVADA);
        sol.setIdUsuarioObserva(validadorObservador);
        sol.registrarValidadorObservador(validadorObservador);
        assertThatThrownBy(() -> solicitudService.aprobar(301L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(EstadoInvalidoException.class);

        // 3. Estado RECHAZADA -> IllegalStateException sin crear depósito
        sol.setEstadoSolicitud(EstadoSolicitud.RECHAZADA);
        assertThatThrownBy(() -> solicitudService.aprobar(301L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(IllegalStateException.class);

        // 4. Validador que observó previamente o subsanador -> AutoaprobacionException
        sol.setEstadoSolicitud(EstadoSolicitud.PENDIENTE);
        assertThatThrownBy(() -> solicitudService.aprobar(301L, validadorObservador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(AutoaprobacionException.class);

        sol.setIdUsuarioSubsana(validadorObservador);
        assertThatThrownBy(() -> solicitudService.aprobar(301L, validadorObservador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(AutoaprobacionException.class);

        // 5. Beneficiario sin asociación activa vigente -> AsociacionNoActivaException
        when(expedienteRepository.findById(20L)).thenReturn(Optional.of(exp));
        when(beneficiarioRepository.findById(10L)).thenReturn(Optional.of(asociacionActiva.getBeneficiario()));
        when(asociacionRepository.findIdAsociacionVigenteParaConsulta(
            eq(20L), eq(10L), eq(EstadoAsociacion.ACTIVO), any(Instant.class)))
            .thenReturn(Optional.empty());
        assertThatThrownBy(() -> solicitudService.aprobar(301L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(AsociacionNoActivaException.class);

        verify(depositoRepository, never()).saveAndFlush(any());
        verify(versionRepository, never()).save(any());
        verify(historialRepository, never()).save(any());

        // 6. Idempotencia: ya APROBADA por usuarioValidador retorna DTO con idDeposito sin efectos repetidos
        DepositoJudicial depCreado = DepositoJudicial.builder().idDeposito(701L).numeroDeposito("DEP-2026-ALTA-101").build();
        sol.setEstadoSolicitud(EstadoSolicitud.APROBADA);
        sol.setIdUsuarioValida(usuarioValidador);
        sol.setDeposito(depCreado);

        SolicitudCambioResponse retry = solicitudService.aprobar(301L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR"));
        assertThat(retry.estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        assertThat(retry.idDeposito()).isEqualTo(701L);
        verify(outboxService, never()).registrarEvento(any(), any(), any(), any());

        UUID otroValidador = UUID.randomUUID();
        assertThatThrownBy(() -> solicitudService.aprobar(301L, otroValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(EstadoInvalidoException.class);
    }

    @Test
    @DisplayName("TASK-JUD-DEP-04: Duplicidad por prevalidación o UNIQUE en saveAndFlush lanza SolicitudDuplicadaException y propaga fallos de historial/Outbox")
    void aprobarAltaDeposito_duplicidadYFallosRollback() {
        Expediente exp = asociacionActiva.getExpediente();
        String datosCanonicos = """
            {
              "numeroDeposito": "DEP-2026-RACE",
              "depositante": "Consignante",
              "monto": 1000.00,
              "fechaEmision": "2026-11-26T09:00:00Z",
              "organoJurisdiccional": "Juzgado",
              "secretario": "Sec",
              "demandante": "Dem",
              "demandado": "Ddo"
            }
            """;

        SolicitudCambio sol = SolicitudCambio.builder()
            .idSolicitudCambio(302L)
            .expediente(exp)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.ALTA_DEPOSITO)
            .datosPropuestos(datosCanonicos)
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();
        when(solicitudRepository.findByIdWithLock(302L)).thenReturn(Optional.of(sol));
        when(expedienteRepository.findById(20L)).thenReturn(Optional.of(exp));

        // 1. Pre-check positivo -> SolicitudDuplicadaException sin saveAndFlush
        when(depositoRepository.findByNumeroDeposito("DEP-2026-RACE"))
            .thenReturn(Optional.of(DepositoJudicial.builder().idDeposito(1L).build()));
        assertThatThrownBy(() -> solicitudService.aprobar(302L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(SolicitudDuplicadaException.class);
        verify(depositoRepository, never()).saveAndFlush(any());

        // 2. Carrera concurrente en saveAndFlush (violación UNIQUE deposito_judicial_numero_deposito_key)
        when(depositoRepository.findByNumeroDeposito("DEP-2026-RACE")).thenReturn(Optional.empty());
        when(depositoRepository.saveAndFlush(any(DepositoJudicial.class)))
            .thenThrow(new DataIntegrityViolationException(
                "could not execute statement",
                new RuntimeException("ERROR: duplicate key value violates unique constraint \"deposito_judicial_numero_deposito_key\"")));

        assertThatThrownBy(() -> solicitudService.aprobar(302L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(SolicitudDuplicadaException.class)
            .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain("deposito_judicial_numero_deposito_key"));
        verify(versionRepository, never()).save(any());
        verify(historialRepository, never()).save(any());
        verify(outboxService, never()).registrarEvento(any(), any(), any(), any());

        // 3. Fallo en historial propaga excepción antes de auditoría/Outbox
        org.mockito.Mockito.reset(depositoRepository, versionRepository, historialRepository, outboxService, auditoria);
        when(depositoRepository.findByNumeroDeposito("DEP-2026-RACE")).thenReturn(Optional.empty());
        when(depositoRepository.saveAndFlush(any(DepositoJudicial.class))).thenAnswer(inv -> {
            DepositoJudicial d = inv.getArgument(0);
            d.setIdDeposito(702L);
            return d;
        });
        when(versionRepository.save(any(DepositoVersion.class))).thenAnswer(inv -> inv.getArgument(0));
        when(historialRepository.save(any(HistorialDeposito.class)))
            .thenThrow(new IllegalStateException("Fallo simulado en historial"));

        assertThatThrownBy(() -> solicitudService.aprobar(302L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("historial");
        verify(outboxService, never()).registrarEvento(any(), any(), any(), any());

        // 4. Fallo en Outbox propaga excepción para rollback transaccional completo
        org.mockito.Mockito.reset(historialRepository, solicitudRepository, auditoria, outboxService);
        sol.setEstadoSolicitud(EstadoSolicitud.PENDIENTE);
        sol.setDeposito(null);
        when(solicitudRepository.findByIdWithLock(302L)).thenReturn(Optional.of(sol));
        when(solicitudRepository.saveAndFlush(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));
        when(outboxService.registrarEvento(eq("DEPOSITO_REGISTRADO"), any(), any(), any()))
            .thenThrow(new IllegalStateException("Fallo simulado en outbox"));

        assertThatThrownBy(() -> solicitudService.aprobar(302L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("outbox");
    }

    @Test
    @DisplayName("TASK-JUD-DEP-04-HARDEN-01 (H1): Spring exige repositorios indispensables (fail-fast) y permite omitir únicamente auditoriaRepository")
    void springInyeccionFailFast_exigeRepositoriosDeAltaDepositoYOpcionalidadControladaEnAuditoria() {
        for (String omitido : List.of("historialRepository", "versionRepository", "beneficiarioRepository")) {
            try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
                if (!"historialRepository".equals(omitido)) {
                    ctx.registerBean(HistorialDepositoRepository.class, () -> historialRepository);
                }
                if (!"versionRepository".equals(omitido)) {
                    ctx.registerBean(DepositoVersionRepository.class, () -> versionRepository);
                }
                if (!"beneficiarioRepository".equals(omitido)) {
                    ctx.registerBean(BeneficiarioRepository.class, () -> beneficiarioRepository);
                }
                ctx.registerBean(SolicitudCambioRepository.class, () -> solicitudRepository);
                ctx.registerBean(DepositoJudicialRepository.class, () -> depositoRepository);
                ctx.registerBean(ExpedienteRepository.class, () -> expedienteRepository);
                ctx.registerBean(BeneficiarioExpedienteRepository.class, () -> asociacionRepository);
                ctx.registerBean(AuditoriaJudicialService.class, () -> auditoria);
                ctx.registerBean(OutboxService.class, () -> outboxService);
                ctx.registerBean(ObjectMapper.class, () -> objectMapper);
                ctx.register(SolicitudCambioService.class);

                assertThatThrownBy(ctx::refresh)
                    .as("El contexto Spring debe fallar al iniciar cuando falta %s", omitido)
                    .isInstanceOf(UnsatisfiedDependencyException.class);
            }
        }

        // Con todas las dependencias productivas requeridas presentes y sin AuditoriaJudicialRepository sí inicia
        try (AnnotationConfigApplicationContext okCtx = new AnnotationConfigApplicationContext()) {
            okCtx.registerBean(SolicitudCambioRepository.class, () -> solicitudRepository);
            okCtx.registerBean(DepositoJudicialRepository.class, () -> depositoRepository);
            okCtx.registerBean(DepositoVersionRepository.class, () -> versionRepository);
            okCtx.registerBean(HistorialDepositoRepository.class, () -> historialRepository);
            okCtx.registerBean(ExpedienteRepository.class, () -> expedienteRepository);
            okCtx.registerBean(BeneficiarioRepository.class, () -> beneficiarioRepository);
            okCtx.registerBean(BeneficiarioExpedienteRepository.class, () -> asociacionRepository);
            okCtx.registerBean(AuditoriaJudicialService.class, () -> auditoria);
            okCtx.registerBean(OutboxService.class, () -> outboxService);
            okCtx.registerBean(ObjectMapper.class, () -> objectMapper);
            okCtx.register(SolicitudCambioService.class);
            okCtx.refresh();

            assertThat(okCtx.getBean(SolicitudCambioService.class)).isNotNull();
        }
    }

    @Test
    @DisplayName("TASK-JUD-DEP-04-HARDEN-01 (H1): Constructor reducido legacy sin historial rechaza aprobar ALTA_DEPOSITO antes de persistir")
    void defensaDominio_constructorLegacySinHistorialRechazaAprobacionAltaAntesDePersistir() {
        SolicitudCambioService servicioSinHistorial = new SolicitudCambioService(
            solicitudRepository, depositoRepository, versionRepository, expedienteRepository,
            beneficiarioRepository, asociacionRepository, auditoria, auditoriaRepository,
            outboxService, objectMapper);

        Expediente exp = asociacionActiva.getExpediente();
        SolicitudCambio sol = SolicitudCambio.builder()
            .idSolicitudCambio(303L)
            .expediente(exp)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.ALTA_DEPOSITO)
            .datosPropuestos("""
                {
                  "numeroDeposito": "DEP-2026-NO-HIST",
                  "depositante": "Consignante",
                  "monto": 500.00,
                  "fechaEmision": "2026-11-26T09:00:00Z",
                  "organoJurisdiccional": "Juzgado",
                  "secretario": "Sec",
                  "demandante": "Dem",
                  "demandado": "Ddo"
                }
                """)
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();
        when(solicitudRepository.findByIdWithLock(303L)).thenReturn(Optional.of(sol));
        when(expedienteRepository.findById(20L)).thenReturn(Optional.of(exp));
        when(depositoRepository.findByNumeroDeposito("DEP-2026-NO-HIST")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servicioSinHistorial.aprobar(303L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("HistorialDepositoRepository");

        verify(depositoRepository, never()).saveAndFlush(any());
        verify(versionRepository, never()).save(any());
        verify(outboxService, never()).registrarEvento(any(), any(), any(), any());
    }

    @Test
    @DisplayName("TASK-JUD-DEP-04-HARDEN-01 (H2): Errores NOT NULL (23502) y CHECK (23514) sobre numero_deposito no se traducen a SolicitudDuplicadaException")
    void guardarAltaDeposito_notNullYCheckSobreNumeroDepositoNoSeClasificanComoDuplicado() {
        Expediente exp = asociacionActiva.getExpediente();
        SolicitudCambio sol = SolicitudCambio.builder()
            .idSolicitudCambio(304L)
            .expediente(exp)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.ALTA_DEPOSITO)
            .datosPropuestos("""
                {
                  "numeroDeposito": "DEP-2026-ERR-TYPE",
                  "depositante": "Consignante",
                  "monto": 600.00,
                  "fechaEmision": "2026-11-26T09:00:00Z",
                  "organoJurisdiccional": "Juzgado",
                  "secretario": "Sec",
                  "demandante": "Dem",
                  "demandado": "Ddo"
                }
                """)
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();

        when(solicitudRepository.findByIdWithLock(304L)).thenReturn(Optional.of(sol));
        when(expedienteRepository.findById(20L)).thenReturn(Optional.of(exp));
        when(depositoRepository.findByNumeroDeposito("DEP-2026-ERR-TYPE")).thenReturn(Optional.empty());

        DataIntegrityViolationException notNullEx = new DataIntegrityViolationException(
            "could not execute statement",
            new java.sql.SQLException(
                "ERROR: null value in column \"numero_deposito\" violates not-null constraint",
                "23502"));
        when(depositoRepository.saveAndFlush(any(DepositoJudicial.class))).thenThrow(notNullEx);

        assertThatThrownBy(() -> solicitudService.aprobar(304L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isSameAs(notNullEx)
            .isNotInstanceOf(SolicitudDuplicadaException.class);

        DataIntegrityViolationException checkEx = new DataIntegrityViolationException(
            "could not execute statement",
            new org.hibernate.exception.ConstraintViolationException(
                "violates check constraint",
                new java.sql.SQLException("ERROR: new row violates check constraint on column \"numero_deposito\"", "23514"),
                "chk_numero_deposito_formato"));
        when(depositoRepository.saveAndFlush(any(DepositoJudicial.class))).thenThrow(checkEx);

        assertThatThrownBy(() -> solicitudService.aprobar(304L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isSameAs(checkEx)
            .isNotInstanceOf(SolicitudDuplicadaException.class);
    }

    @Test
    @DisplayName("TASK-JUD-DEP-04-HARDEN-01 (H3): Aprobar ALTA_DEPOSITO con beneficiario opcional null materializa sin consultar asociación")
    void aprobarAltaDeposito_beneficiarioOpcionalNull_materializaSinConsultarAsociacion() {
        Expediente exp = asociacionActiva.getExpediente();
        SolicitudCambio solSinBen = SolicitudCambio.builder()
            .idSolicitudCambio(305L)
            .expediente(exp)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.ALTA_DEPOSITO)
            .datosPropuestos("""
                {
                  "numeroDeposito": "DEP-2026-SIN-BEN",
                  "depositante": "Consignante Sin Ben",
                  "moneda": "PEN",
                  "monto": 1250.00,
                  "fechaEmision": "2026-11-26T09:30:00Z",
                  "organoJurisdiccional": "Juzgado Civil",
                  "secretario": "Sec. Torres",
                  "demandante": "Parte A",
                  "demandado": "Consignante Sin Ben"
                }
                """)
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();

        when(solicitudRepository.findByIdWithLock(305L)).thenReturn(Optional.of(solSinBen));
        when(expedienteRepository.findById(20L)).thenReturn(Optional.of(exp));
        when(depositoRepository.findByNumeroDeposito("DEP-2026-SIN-BEN")).thenReturn(Optional.empty());
        when(depositoRepository.saveAndFlush(any(DepositoJudicial.class))).thenAnswer(inv -> {
            DepositoJudicial d = inv.getArgument(0);
            d.setIdDeposito(705L);
            return d;
        });
        when(versionRepository.save(any(DepositoVersion.class))).thenAnswer(inv -> inv.getArgument(0));
        when(historialRepository.save(any(HistorialDeposito.class))).thenAnswer(inv -> inv.getArgument(0));
        when(solicitudRepository.saveAndFlush(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));

        SolicitudCambioResponse resp = solicitudService.aprobar(
            305L, usuarioValidador, "10.0.0.5", Set.of("DEPOSITO_VALIDAR"));

        assertThat(resp.estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        assertThat(resp.idDeposito()).isEqualTo(705L);

        ArgumentCaptor<DepositoJudicial> depCaptor = ArgumentCaptor.forClass(DepositoJudicial.class);
        verify(depositoRepository).saveAndFlush(depCaptor.capture());
        assertThat(depCaptor.getValue().getBeneficiario()).isNull();
        verify(versionRepository).save(any(DepositoVersion.class));
        verify(historialRepository).save(any(HistorialDeposito.class));
        verify(auditoria).registrar(eq(usuarioValidador), eq("DEPOSITO_REGISTRADO"), eq("deposito_judicial"), eq("705"), anyString(), eq("10.0.0.5"));
        verify(auditoria).registrar(eq(usuarioValidador), eq("SOLICITUD_APROBADA"), eq("solicitud_cambio"), eq("305"), anyString(), eq("10.0.0.5"));
        verify(outboxService).registrarEvento(eq("DEPOSITO_REGISTRADO"), eq("deposito_judicial"), eq("705"), anyString());
        verify(outboxService).registrarEvento(eq("SOLICITUD_APROBADA"), eq("solicitud_cambio"), eq("305"), anyString());
        verifyNoInteractions(beneficiarioRepository, asociacionRepository);
    }

    @Test
    @DisplayName("TASK-JUD-DEP-04-HARDEN-01 (H3): Si asociación pasa a no vigente entre lectura inicial y findByIdWithLock rechaza sin materializar")
    void aprobarAltaDeposito_asociacionRevocadaEntreLecturaInicialYLock_rechazaSinMaterializar() {
        Expediente exp = asociacionActiva.getExpediente();
        Beneficiario ben = asociacionActiva.getBeneficiario();
        SolicitudCambio sol = SolicitudCambio.builder()
            .idSolicitudCambio(306L)
            .expediente(exp)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.ALTA_DEPOSITO)
            .datosPropuestos("""
                {
                  "idBeneficiario": 10,
                  "numeroDeposito": "DEP-2026-RACE-REV-UNIT",
                  "depositante": "Consignante Race",
                  "monto": 800.00,
                  "fechaEmision": "2026-11-26T09:45:00Z",
                  "organoJurisdiccional": "Juzgado",
                  "secretario": "Sec",
                  "demandante": "Dem",
                  "demandado": "Ddo"
                }
                """)
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();

        BeneficiarioExpediente yaRevocadaAlBloquear = BeneficiarioExpediente.builder()
            .idRelacion(50L)
            .beneficiario(ben)
            .expediente(exp)
            .relacionExpediente("DEMANDANTE")
            .estadoAsociacion(EstadoAsociacion.REVOCADO)
            .autorizado(false)
            .fechaInicio(Instant.now().minusSeconds(3600))
            .fechaFin(Instant.now().minusSeconds(5))
            .build();

        when(solicitudRepository.findByIdWithLock(306L)).thenReturn(Optional.of(sol));
        when(expedienteRepository.findById(20L)).thenReturn(Optional.of(exp));
        when(beneficiarioRepository.findById(10L)).thenReturn(Optional.of(ben));
        when(asociacionRepository.findIdAsociacionVigenteParaConsulta(
            eq(20L), eq(10L), eq(EstadoAsociacion.ACTIVO), any(Instant.class)))
            .thenReturn(Optional.of(50L));
        when(asociacionRepository.findByIdWithLock(50L)).thenReturn(Optional.of(yaRevocadaAlBloquear));

        assertThatThrownBy(() -> solicitudService.aprobar(306L, usuarioValidador, "10.0.0.9", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(AsociacionNoActivaException.class);

        InOrder ordenLocks = inOrder(solicitudRepository, asociacionRepository);
        ordenLocks.verify(solicitudRepository).findByIdWithLock(306L);
        ordenLocks.verify(asociacionRepository).findByIdWithLock(50L);

        verify(depositoRepository, never()).saveAndFlush(any());
        verify(versionRepository, never()).save(any());
        verify(historialRepository, never()).save(any());
        verify(outboxService, never()).registrarEvento(any(), any(), any(), any());
    }

    // ── Aprobación transaccional de MODIFICACION_DEPOSITO (TASK-JUD-DEP-05) ──

    @Test
    @DisplayName("TASK-JUD-DEP-05: Aprobar MODIFICACION_DEPOSITO conserva datos bancarios y DepositoJudicial intacto, aplica tri-estado, historial, 2 auditorías y 2 Outbox")
    void aprobarModificacionDeposito_valida_materializaVersionAdminYConservaDepositoIntacto() throws Exception {
        Expediente exp = asociacionActiva.getExpediente();
        Beneficiario ben = asociacionActiva.getBeneficiario();
        Instant creadoBase = Instant.parse("2026-11-26T07:00:00Z");
        Instant actualizadoBase = Instant.parse("2026-11-26T07:30:00Z");
        DepositoJudicial deposito = DepositoJudicial.builder()
            .idDeposito(100L)
            .expediente(exp)
            .beneficiario(ben)
            .numeroDeposito("DEP-2026-MOD-001")
            .depositante("Banco Nación Consignante")
            .moneda("PEN")
            .monto(new BigDecimal("2500.00"))
            .estadoDeposito(EstadoDeposito.OBSERVADO)
            .fechaEmision(creadoBase)
            .versionControl(3L)
            .creadoEn(creadoBase)
            .actualizadoEn(actualizadoBase)
            .build();

        UUID uuidPrevio = UUID.fromString("11111111-1111-4111-8111-111111111111");
        String hashPrevio = "a".repeat(64);
        DepositoVersion versionV1 = DepositoVersion.builder()
            .idVersion(50L)
            .deposito(deposito)
            .numeroDeposito("DEP-2026-MOD-001")
            .depositante("Banco Nación Consignante")
            .moneda("PEN")
            .monto(new BigDecimal("2500.00"))
            .organoJurisdiccional("1er Juzgado de Familia")
            .secretario("Dr. Antiguo")
            .demandante("Ana Rojas")
            .demandado("Demandado Inicial")
            .motivoDeposito("Pensión alimenticia inicial")
            .proveidoArchivoUuid(uuidPrevio)
            .proveidoHashSha256(hashPrevio)
            .esVigente(true)
            .creadoEn(creadoBase)
            .build();

        UUID uuidNuevo = UUID.fromString("22222222-2222-4222-8222-222222222222");
        String propuesta = """
            {
              "accion": "MODIFICACION_DEPOSITO",
              "organoJurisdiccional": "2do Juzgado de Familia",
              "secretario": "Dr. Nuevo",
              "demandante": "Ana Rojas Huamán",
              "demandado": "Demandado Rectificado",
              "proveidoArchivoUuid": null,
              "proveidoHashSha256": "%s",
              "motivoCambio": "Resolución administrativa N° 44"
            }
            """.formatted("B".repeat(64));

        // omitido: motivoDeposito (debe conservar V1); null: proveidoArchivoUuid (debe limpiar a null); valor: proveidoHashSha256
        SolicitudCambio solMod = SolicitudCambio.builder()
            .idSolicitudCambio(400L)
            .deposito(deposito)
            .expediente(exp)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.MODIFICACION_DEPOSITO)
            .datosAnteriores("{\"idVersionVigente\":50}")
            .datosPropuestos(propuesta)
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();

        when(solicitudRepository.findByIdWithLock(400L)).thenReturn(Optional.of(solMod));
        when(solicitudRepository.findIdDepositoByIdSolicitudCambio(400L)).thenReturn(Optional.of(100L));
        when(depositoRepository.findByIdWithLock(100L)).thenReturn(Optional.of(deposito));
        when(versionRepository.findVersionVigente(100L)).thenReturn(Optional.of(versionV1));
        when(versionRepository.saveAndFlush(any(DepositoVersion.class))).thenAnswer(inv -> {
            DepositoVersion v = inv.getArgument(0);
            if (v.getIdVersion() == null) {
                v.setIdVersion(51L);
            }
            return v;
        });
        when(historialRepository.save(any(HistorialDeposito.class))).thenAnswer(inv -> inv.getArgument(0));
        when(solicitudRepository.saveAndFlush(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));

        SolicitudCambioResponse resp = solicitudService.aprobar(
            400L, usuarioValidador, "10.20.30.40", Set.of("DEPOSITO_VALIDAR"));

        assertThat(resp.estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        assertThat(resp.idUsuarioValida()).isEqualTo(usuarioValidador);

        // DepositoJudicial completamente intacto (incluidos versionControl y actualizadoEn)
        assertThat(deposito.getNumeroDeposito()).isEqualTo("DEP-2026-MOD-001");
        assertThat(deposito.getDepositante()).isEqualTo("Banco Nación Consignante");
        assertThat(deposito.getMoneda()).isEqualTo("PEN");
        assertThat(deposito.getMonto()).isEqualByComparingTo("2500.00");
        assertThat(deposito.getEstadoDeposito()).isEqualTo(EstadoDeposito.OBSERVADO);
        assertThat(deposito.getVersionControl()).isEqualTo(3L);
        assertThat(deposito.getActualizadoEn()).isEqualTo(actualizadoBase);
        verify(depositoRepository, never()).save(any());
        verify(depositoRepository, never()).saveAndFlush(any());

        ArgumentCaptor<DepositoVersion> verCaptor = ArgumentCaptor.forClass(DepositoVersion.class);
        verify(versionRepository, times(2)).saveAndFlush(verCaptor.capture());
        DepositoVersion vDesactivada = verCaptor.getAllValues().get(0);
        DepositoVersion vNueva = verCaptor.getAllValues().get(1);

        assertThat(vDesactivada.getIdVersion()).isEqualTo(50L);
        assertThat(vDesactivada.isEsVigente()).isFalse();

        assertThat(vNueva.getIdVersion()).isEqualTo(51L);
        assertThat(vNueva.isEsVigente()).isTrue();
        // Datos financieros copiados intactos de V1
        assertThat(vNueva.getNumeroDeposito()).isEqualTo("DEP-2026-MOD-001");
        assertThat(vNueva.getDepositante()).isEqualTo("Banco Nación Consignante");
        assertThat(vNueva.getMoneda()).isEqualTo("PEN");
        assertThat(vNueva.getMonto()).isEqualByComparingTo("2500.00");
        // Datos administrativos y tri-estado aplicados
        assertThat(vNueva.getOrganoJurisdiccional()).isEqualTo("2do Juzgado de Familia");
        assertThat(vNueva.getSecretario()).isEqualTo("Dr. Nuevo");
        assertThat(vNueva.getDemandante()).isEqualTo("Ana Rojas Huamán");
        assertThat(vNueva.getDemandado()).isEqualTo("Demandado Rectificado");
        assertThat(vNueva.getMotivoDeposito()).isEqualTo("Pensión alimenticia inicial"); // omitido -> conserva
        assertThat(vNueva.getProveidoArchivoUuid()).isNull(); // null explícito -> limpia
        assertThat(vNueva.getProveidoHashSha256()).isEqualTo("b".repeat(64)); // valor -> sustituye normalizado

        ArgumentCaptor<HistorialDeposito> histCaptor = ArgumentCaptor.forClass(HistorialDeposito.class);
        verify(historialRepository).save(histCaptor.capture());
        HistorialDeposito hist = histCaptor.getValue();
        assertThat(hist.getIdSolicitudCambio()).isEqualTo(400L);
        assertThat(hist.getEstadoAnterior()).isEqualTo("OBSERVADO");
        assertThat(hist.getEstadoNuevo()).isEqualTo("OBSERVADO");
        assertThat(hist.getObservacion()).contains("400").contains("Resolución administrativa N° 44");

        InOrder locks = inOrder(solicitudRepository, depositoRepository, versionRepository, historialRepository);
        locks.verify(solicitudRepository).findByIdWithLock(400L);
        locks.verify(solicitudRepository).findIdDepositoByIdSolicitudCambio(400L);
        locks.verify(depositoRepository).findByIdWithLock(100L);
        locks.verify(versionRepository).findVersionVigente(100L);
        locks.verify(versionRepository).saveAndFlush(vDesactivada);
        locks.verify(versionRepository).saveAndFlush(vNueva);
        locks.verify(historialRepository).save(any(HistorialDeposito.class));
        locks.verify(solicitudRepository).saveAndFlush(solMod);

        ArgumentCaptor<String> audVerDet = ArgumentCaptor.forClass(String.class);
        verify(auditoria).registrar(eq(usuarioValidador), eq("DEPOSITO_VERSIONADO"), eq("deposito_judicial"), eq("100"), audVerDet.capture(), eq("10.20.30.40"));
        verify(auditoria).registrar(eq(usuarioValidador), eq("SOLICITUD_APROBADA"), eq("solicitud_cambio"), eq("400"), anyString(), eq("10.20.30.40"));
        JsonNode audJson = objectMapper.readTree(audVerDet.getValue());
        assertThat(audJson.get("idVersion").asLong()).isEqualTo(51L);
        assertThat(audJson.get("idVersionAnterior").asLong()).isEqualTo(50L);
        assertThat(audJson.has("dni")).isFalse();

        ArgumentCaptor<String> outboxVer = ArgumentCaptor.forClass(String.class);
        verify(outboxService).registrarEvento(eq("DEPOSITO_VERSIONADO"), eq("deposito_judicial"), eq("100"), outboxVer.capture());
        verify(outboxService).registrarEvento(eq("SOLICITUD_APROBADA"), eq("solicitud_cambio"), eq("400"), anyString());
        JsonNode outboxJson = objectMapper.readTree(outboxVer.getValue());
        assertThat(outboxJson.get("idVersion").asLong()).isEqualTo(51L);
        assertThat(outboxJson.get("idVersionAnterior").asLong()).isEqualTo(50L);
        assertThat(outboxJson.get("idDeposito").asLong()).isEqualTo(100L);
        assertThat(outboxJson.get("idSolicitudCambio").asLong()).isEqualTo(400L);
        assertThat(outboxJson.get("numeroDeposito").asText()).isEqualTo("DEP-2026-MOD-001");
        assertThat(outboxJson.get("monto").decimalValue()).isEqualByComparingTo("2500.00");
        assertThat(outboxJson.get("moneda").asText()).isEqualTo("PEN");
        assertThat(outboxJson.get("estadoDeposito").asText()).isEqualTo("OBSERVADO");
        assertThat(outboxJson.get("motivoCambio").asText()).isEqualTo("Resolución administrativa N° 44");
    }

    @Test
    @DisplayName("TASK-JUD-DEP-05: Aprobar MODIFICACION_DEPOSITO rechaza versión base obsoleta/ausente, depósito terminal e inconsistencia financiera antes de desactivar V1")
    void aprobarModificacionDeposito_rechazaVersionBaseObsoletaTerminalEInconsistenciaFinanciera() {
        Expediente exp = asociacionActiva.getExpediente();
        DepositoJudicial deposito = DepositoJudicial.builder()
            .idDeposito(101L)
            .expediente(exp)
            .numeroDeposito("DEP-2026-CONS-001")
            .depositante("Consignante Base")
            .moneda("PEN")
            .monto(new BigDecimal("1800.00"))
            .estadoDeposito(EstadoDeposito.DISPONIBLE_COBRO)
            .build();
        DepositoVersion versionActual = DepositoVersion.builder()
            .idVersion(61L)
            .deposito(deposito)
            .numeroDeposito("DEP-2026-CONS-001")
            .depositante("Consignante Base")
            .moneda("PEN")
            .monto(new BigDecimal("1800.00"))
            .organoJurisdiccional("1er Juzgado")
            .secretario("Dr. A")
            .demandante("Ana")
            .demandado("Beto")
            .esVigente(true)
            .build();

        String propuestaValida = """
            {
              "organoJurisdiccional": "2do Juzgado",
              "secretario": "Dr. B",
              "demandante": "Ana",
              "demandado": "Beto",
              "motivoCambio": "Actualización válida"
            }
            """;

        SolicitudCambio sol = SolicitudCambio.builder()
            .idSolicitudCambio(401L)
            .deposito(deposito)
            .expediente(exp)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.MODIFICACION_DEPOSITO)
            .datosAnteriores("{\"idVersionVigente\":60}")
            .datosPropuestos(propuestaValida)
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();

        when(solicitudRepository.findByIdWithLock(401L)).thenReturn(Optional.of(sol));
        when(solicitudRepository.findIdDepositoByIdSolicitudCambio(401L)).thenReturn(Optional.of(101L));
        when(depositoRepository.findByIdWithLock(101L)).thenReturn(Optional.of(deposito));
        when(versionRepository.findVersionVigente(101L)).thenReturn(Optional.of(versionActual));

        // 1. Discrepancia de idVersionVigente (base=60 vs actual=61)
        assertThatThrownBy(() -> solicitudService.aprobar(401L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(EstadoInvalidoException.class)
            .hasMessageContaining("versión vigente");

        // 2. Snapshot sin idVersionVigente
        sol.setDatosAnteriores("{\"estadoDeposito\":\"DISPONIBLE_COBRO\"}");
        assertThatThrownBy(() -> solicitudService.aprobar(401L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(EstadoInvalidoException.class);

        // 3. Inconsistencia financiera entre DepositoJudicial y DepositoVersion (monto, moneda, depositante, numero)
        sol.setDatosAnteriores("{\"idVersionVigente\":61}");
        versionActual.setMonto(new BigDecimal("1900.00"));
        assertThatThrownBy(() -> solicitudService.aprobar(401L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(EstadoInvalidoException.class)
            .hasMessageContaining("Inconsistencia financiera");

        versionActual.setMonto(new BigDecimal("1800.00"));
        versionActual.setMoneda("USD");
        assertThatThrownBy(() -> solicitudService.aprobar(401L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(EstadoInvalidoException.class)
            .hasMessageContaining("Inconsistencia financiera");

        versionActual.setMoneda("PEN");
        versionActual.setDepositante("Otro Depositante");
        assertThatThrownBy(() -> solicitudService.aprobar(401L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(EstadoInvalidoException.class)
            .hasMessageContaining("Inconsistencia financiera");

        versionActual.setDepositante("Consignante Base");
        versionActual.setNumeroDeposito("DEP-OTRO");
        assertThatThrownBy(() -> solicitudService.aprobar(401L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(EstadoInvalidoException.class)
            .hasMessageContaining("Inconsistencia financiera");

        // 4. Depósito terminal COBRADO_TOTAL
        versionActual.setNumeroDeposito("DEP-2026-CONS-001");
        deposito.setEstadoDeposito(EstadoDeposito.COBRADO_TOTAL);
        assertThatThrownBy(() -> solicitudService.aprobar(401L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(EstadoInvalidoException.class)
            .hasMessageContaining("terminal");

        assertThat(versionActual.isEsVigente()).isTrue();
        assertThat(sol.getEstadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        verify(versionRepository, never()).saveAndFlush(any());
        verify(historialRepository, never()).save(any());
        verify(outboxService, never()).registrarEvento(any(), any(), any(), any());
    }

    @Test
    @DisplayName("TASK-JUD-DEP-05: Aprobar MODIFICACION_DEPOSITO valida cuatro ojos, idempotencia, payload con financieros y propagación de fallos")
    void aprobarModificacionDeposito_cuatroOjosIdempotenciaYRollback() {
        Expediente exp = asociacionActiva.getExpediente();
        DepositoJudicial deposito = DepositoJudicial.builder()
            .idDeposito(102L)
            .expediente(exp)
            .numeroDeposito("DEP-2026-IDEM-001")
            .depositante("Consignante")
            .moneda("PEN")
            .monto(new BigDecimal("900.00"))
            .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
            .build();
        DepositoVersion versionVigente = DepositoVersion.builder()
            .idVersion(70L)
            .deposito(deposito)
            .numeroDeposito("DEP-2026-IDEM-001")
            .depositante("Consignante")
            .moneda("PEN")
            .monto(new BigDecimal("900.00"))
            .organoJurisdiccional("Juzgado")
            .secretario("Sec")
            .demandante("Dem")
            .demandado("Ddo")
            .esVigente(true)
            .build();

        UUID observador = UUID.randomUUID();
        SolicitudCambio sol = SolicitudCambio.builder()
            .idSolicitudCambio(402L)
            .deposito(deposito)
            .expediente(exp)
            .idUsuarioRegistra(usuarioRegistrador)
            .tipoCambio(TipoCambio.MODIFICACION_DEPOSITO)
            .datosAnteriores("{\"idVersionVigente\":70}")
            .datosPropuestos("{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"monto\":999,\"motivoCambio\":\"Ilegal\"}")
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();

        when(solicitudRepository.findByIdWithLock(402L)).thenReturn(Optional.of(sol));
        when(solicitudRepository.findIdDepositoByIdSolicitudCambio(402L)).thenReturn(Optional.of(102L));
        when(depositoRepository.findByIdWithLock(102L)).thenReturn(Optional.of(deposito));

        // 1. Payload legado con monto en BD -> rechaza con IllegalArgumentException antes de consultar versión ni desactivar
        assertThatThrownBy(() -> solicitudService.aprobar(402L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("monto");

        // 2. Separación de observador y subsanador
        SolicitudCambio solValida = SolicitudCambio.builder()
            .idSolicitudCambio(403L)
            .deposito(deposito)
            .expediente(exp)
            .idUsuarioRegistra(usuarioRegistrador)
            .idUsuarioObserva(observador)
            .idUsuarioSubsana(usuarioRegistrador)
            .validadoresObservadores("[\"" + observador + "\"]")
            .tipoCambio(TipoCambio.MODIFICACION_DEPOSITO)
            .datosAnteriores("{\"idVersionVigente\":70}")
            .datosPropuestos("{\"organoJurisdiccional\":\"J2\",\"secretario\":\"S2\",\"demandante\":\"D2\",\"demandado\":\"Dd2\",\"motivoCambio\":\"Válido\"}")
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();
        when(solicitudRepository.findByIdWithLock(403L)).thenReturn(Optional.of(solValida));

        assertThatThrownBy(() -> solicitudService.aprobar(403L, observador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(AutoaprobacionException.class);
        assertThatThrownBy(() -> solicitudService.aprobar(403L, usuarioRegistrador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(AutoaprobacionException.class);

        // 3. Fallo en Outbox propaga excepción para rollback transaccional completo
        when(solicitudRepository.findIdDepositoByIdSolicitudCambio(403L)).thenReturn(Optional.of(102L));
        when(versionRepository.findVersionVigente(102L)).thenReturn(Optional.of(versionVigente));
        when(versionRepository.saveAndFlush(any(DepositoVersion.class))).thenAnswer(inv -> {
            DepositoVersion v = inv.getArgument(0);
            if (v.getIdVersion() == null) {
                v.setIdVersion(71L);
            }
            return v;
        });
        when(historialRepository.save(any(HistorialDeposito.class))).thenAnswer(inv -> inv.getArgument(0));
        when(solicitudRepository.saveAndFlush(any(SolicitudCambio.class))).thenAnswer(inv -> inv.getArgument(0));
        when(outboxService.registrarEvento(eq("DEPOSITO_VERSIONADO"), any(), any(), any()))
            .thenThrow(new IllegalStateException("Fallo simulado Outbox MODIFICACION_DEPOSITO"));

        assertThatThrownBy(() -> solicitudService.aprobar(403L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Outbox");

        // 4. Idempotencia tras APROBADA: mismo validador -> 200 sin efectos; otro validador -> 422
        org.mockito.Mockito.reset(versionRepository, historialRepository, outboxService, auditoria);
        solValida.setEstadoSolicitud(EstadoSolicitud.APROBADA);
        solValida.setIdUsuarioValida(usuarioValidador);

        SolicitudCambioResponse retry = solicitudService.aprobar(403L, usuarioValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR"));
        assertThat(retry.estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        verifyNoInteractions(versionRepository, historialRepository, outboxService);

        UUID otroValidador = UUID.randomUUID();
        assertThatThrownBy(() -> solicitudService.aprobar(403L, otroValidador, "127.0.0.1", Set.of("DEPOSITO_VALIDAR")))
            .isInstanceOf(EstadoInvalidoException.class);
    }
}
