package pe.gob.pj.ayacucho.judicial.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import pe.gob.pj.ayacucho.judicial.audit.repository.AuditoriaJudicialRepository;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.PageResponse;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SolicitudCambioService — Pruebas Unitarias de Paginación Segura (TASK-GLOBAL-02-FIX-01)")
class SolicitudCambioPaginacionServiceTest {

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

    private static final Set<String> AUTH_AMBAS = Set.of(
        SolicitudCambioService.AUTHORITY_DEPOSITO_VALIDAR,
        SolicitudCambioService.AUTHORITY_ASOCIACION_REVOCAR_VALIDAR
    );
    private static final Set<String> AUTH_SOLO_REVOCACION = Set.of(
        SolicitudCambioService.AUTHORITY_ASOCIACION_REVOCAR_VALIDAR
    );
    private static final Set<String> AUTH_SOLO_DEPOSITO = Set.of(
        SolicitudCambioService.AUTHORITY_DEPOSITO_VALIDAR
    );

    @BeforeEach
    void setUp() {
        solicitudService = new SolicitudCambioService(
            solicitudRepository, depositoRepository, versionRepository, historialRepository,
            expedienteRepository, beneficiarioRepository, asociacionRepository,
            auditoria, auditoriaRepository, outboxService, objectMapper);
    }

    @Test
    @DisplayName("page0_returnsPrimeros — Primera página con metadatos first=true, last=false")
    void page0_returnsPrimeros() {
        List<SolicitudCambio> items = crearListaSolicitudes(1L, 5, TipoCambio.ALTA_DEPOSITO, Instant.parse("2026-11-25T08:00:00Z"));
        Pageable expectedPageable = PageRequest.of(0, 5, fifoSort());
        when(solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(eq(EstadoSolicitud.PENDIENTE), any(), eq(expectedPageable)))
            .thenReturn(new PageImpl<>(items, expectedPageable, 12L));

        PageResponse<SolicitudCambioResponse> resp = solicitudService.listarPendientes(AUTH_AMBAS, 0, 5, null);

        assertThat(resp.content()).hasSize(5);
        assertThat(resp.content().get(0).idSolicitudCambio()).isEqualTo(1L);
        assertThat(resp.content().get(4).idSolicitudCambio()).isEqualTo(5L);
        assertThat(resp.page()).isZero();
        assertThat(resp.size()).isEqualTo(5);
        assertThat(resp.totalElements()).isEqualTo(12L);
        assertThat(resp.totalPages()).isEqualTo(3);
        assertThat(resp.first()).isTrue();
        assertThat(resp.last()).isFalse();
    }

    @Test
    @DisplayName("pageIntermedia_retornaCorrectamente — Página intermedia con first=false y last=false")
    void pageIntermedia_retornaCorrectamente() {
        List<SolicitudCambio> items = crearListaSolicitudes(6L, 5, TipoCambio.MODIFICACION_DEPOSITO, Instant.parse("2026-11-25T09:00:00Z"));
        Pageable expectedPageable = PageRequest.of(1, 5, fifoSort());
        when(solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(eq(EstadoSolicitud.PENDIENTE), any(), eq(expectedPageable)))
            .thenReturn(new PageImpl<>(items, expectedPageable, 12L));

        PageResponse<SolicitudCambioResponse> resp = solicitudService.listarPendientes(AUTH_AMBAS, 1, 5, null);

        assertThat(resp.content()).hasSize(5);
        assertThat(resp.content().get(0).idSolicitudCambio()).isEqualTo(6L);
        assertThat(resp.page()).isEqualTo(1);
        assertThat(resp.size()).isEqualTo(5);
        assertThat(resp.totalElements()).isEqualTo(12L);
        assertThat(resp.totalPages()).isEqualTo(3);
        assertThat(resp.first()).isFalse();
        assertThat(resp.last()).isFalse();
    }

    @Test
    @DisplayName("ultimaPagina_last_true — Última página parcial con first=false y last=true")
    void ultimaPagina_last_true() {
        List<SolicitudCambio> items = crearListaSolicitudes(11L, 2, TipoCambio.REVOCACION_ASOCIACION, Instant.parse("2026-11-25T10:00:00Z"));
        Pageable expectedPageable = PageRequest.of(2, 5, fifoSort());
        when(solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(eq(EstadoSolicitud.PENDIENTE), any(), eq(expectedPageable)))
            .thenReturn(new PageImpl<>(items, expectedPageable, 12L));

        PageResponse<SolicitudCambioResponse> resp = solicitudService.listarPendientes(AUTH_AMBAS, 2, 5, null);

        assertThat(resp.content()).hasSize(2);
        assertThat(resp.content().get(0).idSolicitudCambio()).isEqualTo(11L);
        assertThat(resp.content().get(1).idSolicitudCambio()).isEqualTo(12L);
        assertThat(resp.page()).isEqualTo(2);
        assertThat(resp.totalElements()).isEqualTo(12L);
        assertThat(resp.totalPages()).isEqualTo(3);
        assertThat(resp.first()).isFalse();
        assertThat(resp.last()).isTrue();
    }

    @Test
    @DisplayName("paginaFueraDeRango_retornaContentVacio — page=999 devuelve content vacío sin error")
    void paginaFueraDeRango_retornaContentVacio() {
        Pageable expectedPageable = PageRequest.of(999, 20, fifoSort());
        when(solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(eq(EstadoSolicitud.PENDIENTE), any(), eq(expectedPageable)))
            .thenReturn(new PageImpl<>(List.of(), expectedPageable, 25L));

        PageResponse<SolicitudCambioResponse> resp = solicitudService.listarPendientes(AUTH_AMBAS, 999, 20, null);

        assertThat(resp.content()).isEmpty();
        assertThat(resp.page()).isEqualTo(999);
        assertThat(resp.size()).isEqualTo(20);
        assertThat(resp.totalElements()).isEqualTo(25L);
        assertThat(resp.totalPages()).isEqualTo(2);
        assertThat(resp.first()).isFalse();
        assertThat(resp.last()).isTrue();
    }

    @Test
    @DisplayName("filtroPorTipoAutorizado_retornaSoloEseTipo — Actor con ambas authorities filtra solo REVOCACION_ASOCIACION")
    @SuppressWarnings("unchecked")
    void filtroPorTipoAutorizado_retornaSoloEseTipo() {
        List<SolicitudCambio> revocaciones = crearListaSolicitudes(30L, 1, TipoCambio.REVOCACION_ASOCIACION, Instant.parse("2026-11-25T11:00:00Z"));
        when(solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(eq(EstadoSolicitud.PENDIENTE), any(), any(Pageable.class)))
            .thenReturn(new PageImpl<>(revocaciones, PageRequest.of(0, 20, fifoSort()), 1L));

        PageResponse<SolicitudCambioResponse> resp = solicitudService.listarPendientes(
            AUTH_AMBAS, 0, 20, TipoCambio.REVOCACION_ASOCIACION);

        ArgumentCaptor<Collection<TipoCambio>> tiposCaptor = ArgumentCaptor.forClass(Collection.class);
        verify(solicitudRepository).findByEstadoSolicitudAndTipoCambioIn(
            eq(EstadoSolicitud.PENDIENTE), tiposCaptor.capture(), any(Pageable.class));

        assertThat(tiposCaptor.getValue()).containsExactly(TipoCambio.REVOCACION_ASOCIACION);
        assertThat(resp.content()).hasSize(1);
        assertThat(resp.content().get(0).tipoCambio()).isEqualTo(TipoCambio.REVOCACION_ASOCIACION);
    }

    @Test
    @DisplayName("filtroPorTipoNoAutorizado_lanza403 — Actor sin DEPOSITO_VALIDAR no puede filtrar por ALTA_DEPOSITO")
    void filtroPorTipoNoAutorizado_lanza403() {
        assertThatThrownBy(() -> solicitudService.listarPendientes(
            AUTH_SOLO_REVOCACION, 0, 20, TipoCambio.ALTA_DEPOSITO))
            .isInstanceOf(AccessDeniedException.class)
            .hasMessageContaining("ALTA_DEPOSITO");

        verifyNoInteractions(solicitudRepository);
    }

    @Test
    @DisplayName("filtroPorRevocacionSinAuthority_lanza403 — Actor con solo DEPOSITO_VALIDAR no puede filtrar por REVOCACION_ASOCIACION")
    void filtroPorRevocacionSinAuthority_lanza403() {
        assertThatThrownBy(() -> solicitudService.listarPendientes(
            AUTH_SOLO_DEPOSITO, 0, 20, TipoCambio.REVOCACION_ASOCIACION))
            .isInstanceOf(AccessDeniedException.class)
            .hasMessageContaining("REVOCACION_ASOCIACION");

        verifyNoInteractions(solicitudRepository);
    }

    @Test
    @DisplayName("actorSinAuthoritiesValidacion_lanza403 — Actor sin authorities de validación recibe AccessDeniedException")
    void actorSinAuthoritiesValidacion_lanza403() {
        assertThatThrownBy(() -> solicitudService.listarPendientes(
            Set.of(SolicitudCambioService.AUTHORITY_DEPOSITO_REGISTRAR), 0, 20, null))
            .isInstanceOf(AccessDeniedException.class);

        assertThatThrownBy(() -> solicitudService.listarPendientes(Set.of(), 0, 20, null))
            .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(solicitudRepository);
    }

    @Test
    @DisplayName("totalElements_excluye_tiposNoAutorizados — RBAC filtra en SQL antes de paginar y contar")
    @SuppressWarnings("unchecked")
    void totalElements_excluye_tiposNoAutorizados() {
        List<SolicitudCambio> revocaciones = crearListaSolicitudes(40L, 3, TipoCambio.REVOCACION_ASOCIACION, Instant.parse("2026-11-25T11:30:00Z"));
        when(solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(eq(EstadoSolicitud.PENDIENTE), any(), any(Pageable.class)))
            .thenReturn(new PageImpl<>(revocaciones, PageRequest.of(0, 20, fifoSort()), 3L));

        PageResponse<SolicitudCambioResponse> resp = solicitudService.listarPendientes(AUTH_SOLO_REVOCACION, 0, 20, null);

        ArgumentCaptor<Collection<TipoCambio>> tiposCaptor = ArgumentCaptor.forClass(Collection.class);
        verify(solicitudRepository).findByEstadoSolicitudAndTipoCambioIn(
            eq(EstadoSolicitud.PENDIENTE), tiposCaptor.capture(), any(Pageable.class));

        assertThat(tiposCaptor.getValue()).containsExactly(TipoCambio.REVOCACION_ASOCIACION);
        assertThat(tiposCaptor.getValue()).doesNotContain(
            TipoCambio.ALTA_DEPOSITO, TipoCambio.MODIFICACION_DEPOSITO, TipoCambio.ANULACION_DEPOSITO);
        assertThat(resp.totalElements()).isEqualTo(3L);
        assertThat(resp.content()).hasSize(3);
    }

    @Test
    @DisplayName("ordenDeterministaConEmpateTimestamp — Pageable incluye Sort(fechaRegistro ASC, idSolicitudCambio ASC)")
    void ordenDeterministaConEmpateTimestamp() {
        Instant mismoInstante = Instant.parse("2026-11-25T12:00:00Z");
        List<SolicitudCambio> empates = crearListaSolicitudes(101L, 15, TipoCambio.ALTA_DEPOSITO, mismoInstante);
        when(solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(eq(EstadoSolicitud.PENDIENTE), any(), any(Pageable.class)))
            .thenReturn(new PageImpl<>(empates.subList(0, 10), PageRequest.of(0, 10, fifoSort()), 15L));

        PageResponse<SolicitudCambioResponse> resp = solicitudService.listarPendientes(AUTH_SOLO_DEPOSITO, 0, 10, null);

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(solicitudRepository).findByEstadoSolicitudAndTipoCambioIn(
            eq(EstadoSolicitud.PENDIENTE), any(), pageableCaptor.capture());

        Pageable capturado = pageableCaptor.getValue();
        assertThat(capturado.getPageNumber()).isZero();
        assertThat(capturado.getPageSize()).isEqualTo(10);
        List<Sort.Order> orders = capturado.getSort().toList();
        assertThat(orders).containsExactly(
            Sort.Order.asc("fechaRegistro"),
            Sort.Order.asc("idSolicitudCambio")
        );
        assertThat(resp.content()).extracting(SolicitudCambioResponse::idSolicitudCambio)
            .containsExactly(101L, 102L, 103L, 104L, 105L, 106L, 107L, 108L, 109L, 110L);
    }

    @Test
    @DisplayName("exclusionDeObservadas — Consulta se restringe siempre a EstadoSolicitud.PENDIENTE")
    void exclusionDeObservadas() {
        when(solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(eq(EstadoSolicitud.PENDIENTE), any(), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20, fifoSort()), 0L));

        PageResponse<SolicitudCambioResponse> resp = solicitudService.listarPendientes(AUTH_AMBAS, 0, 20, null);

        verify(solicitudRepository).findByEstadoSolicitudAndTipoCambioIn(
            eq(EstadoSolicitud.PENDIENTE), any(), any(Pageable.class));
        assertThat(resp.content()).isEmpty();
        assertThat(resp.totalElements()).isZero();
        assertThat(resp.totalPages()).isZero();
        assertThat(resp.first()).isTrue();
        assertThat(resp.last()).isTrue();
    }

    @Test
    @DisplayName("incluyeSubsanadas_queVolvieronAPendiente — Solicitud subsanada conserva fechaRegistro y rondaRevision=2")
    void incluyeSubsanadas_queVolvieronAPendiente() {
        Instant fechaOriginal = Instant.parse("2026-11-20T09:00:00Z");
        UUID idRegistra = UUID.randomUUID();
        UUID idValidadorPrevio = UUID.randomUUID();

        BeneficiarioExpediente rel = BeneficiarioExpediente.builder()
            .idRelacion(55L)
            .beneficiario(Beneficiario.builder().idBeneficiario(10L).dni("TESTDNI1").nombres("Luis").apellidos("Paz").build())
            .expediente(Expediente.builder().idExpediente(20L).numeroExpediente("00100-2026-0-AYAC-JR-FA-01").anio(2026).build())
            .relacionExpediente("TITULAR")
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .autorizado(true)
            .fechaInicio(fechaOriginal)
            .idUsuarioRegistra(idRegistra)
            .build();

        SolicitudCambio subsanada = SolicitudCambio.builder()
            .idSolicitudCambio(88L)
            .expediente(rel.getExpediente())
            .beneficiarioExpediente(rel)
            .idUsuarioRegistra(idRegistra)
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .datosPropuestos("{\"motivo\":\"Resolución aclaratoria\"}")
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .fechaRegistro(fechaOriginal)
            .build();
        subsanada.resolver(EstadoSolicitud.OBSERVADA, idValidadorPrevio, "Adjuntar resolución");
        subsanada.subsanarYReenviar(idRegistra, "Adjunto resolución corregida", "a".repeat(64));

        when(solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(eq(EstadoSolicitud.PENDIENTE), any(), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(subsanada), PageRequest.of(0, 20, fifoSort()), 1L));

        PageResponse<SolicitudCambioResponse> resp = solicitudService.listarPendientes(
            AUTH_SOLO_REVOCACION, 0, 20, null);

        assertThat(resp.content()).hasSize(1);
        SolicitudCambioResponse dto = resp.content().get(0);
        assertThat(dto.idSolicitudCambio()).isEqualTo(88L);
        assertThat(dto.idExpediente()).isEqualTo(20L);
        assertThat(dto.idRelacion()).isEqualTo(55L);
        assertThat(dto.idDeposito()).isNull();
        assertThat(dto.estadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(dto.fechaRegistro()).isEqualTo(fechaOriginal);
        assertThat(dto.rondaRevision()).isEqualTo(2);
        assertThat(dto.validadoresObservadores()).containsExactly(idValidadorPrevio);
    }

    private static Sort fifoSort() {
        return Sort.by(Sort.Order.asc("fechaRegistro"), Sort.Order.asc("idSolicitudCambio"));
    }

    private List<SolicitudCambio> crearListaSolicitudes(long startId, int count, TipoCambio tipo, Instant fechaRegistro) {
        List<SolicitudCambio> lista = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            DepositoJudicial dep = tipo != TipoCambio.REVOCACION_ASOCIACION
                ? DepositoJudicial.builder().idDeposito(1000L + i).build()
                : null;
            Expediente exp = Expediente.builder().idExpediente(2000L + i).build();
            lista.add(SolicitudCambio.builder()
                .idSolicitudCambio(startId + i)
                .deposito(dep)
                .expediente(exp)
                .idUsuarioRegistra(UUID.randomUUID())
                .tipoCambio(tipo)
                .datosPropuestos("{\"seq\":" + i + "}")
                .estadoSolicitud(EstadoSolicitud.PENDIENTE)
                .fechaRegistro(fechaRegistro)
                .build());
        }
        return lista;
    }
}
