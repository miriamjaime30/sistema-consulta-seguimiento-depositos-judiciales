package pe.gob.pj.ayacucho.judicial.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;
import pe.gob.pj.ayacucho.judicial.audit.domain.AuditoriaJudicial;
import pe.gob.pj.ayacucho.judicial.audit.repository.AuditoriaJudicialRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiDepositoDetalleResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiDepositoResumenResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiHistorialDepositoResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.PortalBeneficiarioConsultaService;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.PageResponse;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.domain.HistorialDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNoVinculadoException;
import pe.gob.pj.ayacucho.judicial.shared.exception.InvalidQueryParameterException;
import pe.gob.pj.ayacucho.judicial.shared.exception.RecursoBeneficiarioNotFoundException;
import pe.gob.pj.ayacucho.judicial.report.service.ReporteLimiteExcedidoException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PortalBeneficiarioConsultaService — Pruebas Unitarias de Titularidad y Acreditación")
class PortalBeneficiarioConsultaServiceTest {

    @Mock
    private BeneficiarioRepository beneficiarioRepository;
    @Mock
    private BeneficiarioExpedienteRepository asociacionRepository;
    @Mock
    private DepositoVersionRepository versionRepository;
    @Mock
    private SolicitudCambioRepository solicitudRepository;
    @Mock
    private HistorialDepositoRepository historialRepository;
    @Mock
    private AuditoriaJudicialRepository auditoriaRepository;

    private ObjectMapper objectMapper;
    private PortalBeneficiarioConsultaService service;

    private UUID authUserId;
    private UUID staffRegistrador;
    private UUID staffValidador;
    private Beneficiario beneficiario;
    private Expediente expediente;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        service = new PortalBeneficiarioConsultaService(
                beneficiarioRepository,
                asociacionRepository,
                versionRepository,
                solicitudRepository,
                historialRepository,
                auditoriaRepository,
                objectMapper);
        authUserId = UUID.randomUUID();
        staffRegistrador = UUID.randomUUID();
        staffValidador = UUID.randomUUID();

        beneficiario = Beneficiario.builder()
                .idBeneficiario(7L)
                .idUsuario(authUserId)
                .dni("TESTDNI1")
                .nombres("Lucía")
                .apellidos("Paredes")
                .build();

        expediente = Expediente.builder()
                .idExpediente(100L)
                .numeroExpediente("00123-2026-0-AYAC-JR-FA-01")
                .anio(2026)
                .codigoDistritoJudicial("AYAC")
                .tipoOrgano("JR")
                .especialidad("FA")
                .numeroJuzgado("01")
                .estado("EN_TRAMITE")
                .materia("ALIMENTOS")
                .juez("Dr. Castro")
                .secretario("Sec. Vargas")
                .build();
    }

    private DepositoJudicial buildDeposito(Long id, Instant fechaVerificacion) {
        return DepositoJudicial.builder()
                .idDeposito(id)
                .expediente(expediente)
                .beneficiario(beneficiario)
                .numeroDeposito("DEP-2026-" + id)
                .depositante("Consignante Uno")
                .moneda("PEN")
                .monto(new BigDecimal("1250.00"))
                .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
                .fechaEmision(Instant.parse("2026-11-20T10:00:00Z"))
                .fechaUltimaVerificacion(fechaVerificacion)
                .creadoEn(Instant.parse("2026-11-21T10:00:00Z"))
                .build();
    }

    private DepositoVersion buildVersion(Long idVersion, DepositoJudicial d, boolean vigente) {
        return DepositoVersion.builder()
                .idVersion(idVersion)
                .deposito(d)
                .numeroDeposito(d.getNumeroDeposito())
                .depositante(d.getDepositante())
                .moneda(d.getMoneda())
                .monto(d.getMonto())
                .organoJurisdiccional("Juzgado de Familia Ayacucho")
                .secretario("Sec. Vargas")
                .demandante("Lucía Paredes")
                .demandado("Juan Pérez")
                .motivoDeposito("Pensión alimenticia")
                .esVigente(vigente)
                .creadoEn(Instant.parse("2026-11-22T10:00:00Z"))
                .build();
    }

    private String altaPayload(DepositoJudicial d, DepositoVersion v) {
        return """
                {
                  "accion": "ALTA_DEPOSITO",
                  "idExpediente": %d,
                  "idBeneficiario": %d,
                  "numeroDeposito": "%s",
                  "depositante": "%s",
                  "moneda": "%s",
                  "monto": %s,
                  "fechaEmision": "2026-11-20T10:00:00Z",
                  "organoJurisdiccional": "%s",
                  "secretario": "%s",
                  "demandante": "%s",
                  "demandado": "%s",
                  "motivoDeposito": "%s"
                }
                """.formatted(
                d.getExpediente().getIdExpediente(),
                d.getBeneficiario().getIdBeneficiario(),
                v.getNumeroDeposito(),
                v.getDepositante(),
                v.getMoneda(),
                v.getMonto().toPlainString(),
                v.getOrganoJurisdiccional(),
                v.getSecretario(),
                v.getDemandante(),
                v.getDemandado(),
                v.getMotivoDeposito());
    }

    private String modPayload(DepositoVersion v) {
        return """
                {
                  "accion": "MODIFICACION_DEPOSITO",
                  "organoJurisdiccional": "%s",
                  "secretario": "%s",
                  "demandante": "%s",
                  "demandado": "%s",
                  "motivoDeposito": "%s",
                  "motivoCambio": "Actualización administrativa aprobada"
                }
                """.formatted(
                v.getOrganoJurisdiccional(),
                v.getSecretario(),
                v.getDemandante(),
                v.getDemandado(),
                v.getMotivoDeposito());
    }

    private String versionSnapshot(Long versionId) {
        return "{\"idVersionVigente\":" + versionId + "}";
    }

    /** TASK-77F: ALTA_DEPOSITO oficial aprobada con cuatro ojos que originó el depósito. */
    private SolicitudCambio altaAprobada(Long idSolicitud, DepositoJudicial d, DepositoVersion versionInicial, Instant fechaAprob) {
        return new SolicitudCambio(
                idSolicitud, d, expediente, staffRegistrador, staffValidador,
                TipoCambio.ALTA_DEPOSITO, null, altaPayload(d, versionInicial),
                EstadoSolicitud.APROBADA, fechaAprob.minusSeconds(3600), fechaAprob, null, null, null);
    }

    private HistorialDeposito historialDe(DepositoJudicial d, Long idSolicitud) {
        return HistorialDeposito.builder().deposito(d).idSolicitudCambio(idSolicitud).build();
    }

    /** Auditoría DEPOSITO_REGISTRADO emitida por la aprobación de la ALTA (referencia solicitud y depósito). */
    private AuditoriaJudicial auditoriaAlta(Long idAuditoria, DepositoJudicial d, Long idSolicitud, Instant fecha) {
        return new AuditoriaJudicial(idAuditoria, staffValidador, "DEPOSITO_REGISTRADO", "deposito_judicial",
                String.valueOf(d.getIdDeposito()), fecha,
                "{\"idDeposito\":" + d.getIdDeposito() + ",\"idSolicitudCambio\":" + idSolicitud + "}", "10.0.0.1");
    }

    @Test
    @DisplayName("Usuario autenticado sin vínculo en beneficiario lanza BeneficiarioNoVinculadoException (403) sin tocar datos")
    void sinVinculo_lanza403SinConsultarRepositorios() {
        when(beneficiarioRepository.findByIdUsuario(authUserId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.listarMisExpedientes(authUserId, 0, 20, null))
                .isInstanceOf(BeneficiarioNoVinculadoException.class);
        assertThatThrownBy(() -> service.obtenerMiDeposito(authUserId, 1L))
                .isInstanceOf(BeneficiarioNoVinculadoException.class);

        verifyNoInteractions(asociacionRepository, versionRepository, solicitudRepository, historialRepository);
    }

    @Test
    @DisplayName("Sort fuera de whitelist o dirección inválida lanza InvalidQueryParameterException (400)")
    void sortInvalido_lanzaInvalidQueryParameter() {
        when(beneficiarioRepository.findByIdUsuario(authUserId)).thenReturn(Optional.of(beneficiario));

        assertThatThrownBy(() -> service.listarMisExpedientes(authUserId, 0, 20, "versionControl,desc"))
                .isInstanceOf(InvalidQueryParameterException.class);
        assertThatThrownBy(() -> service.listarMisDepositos(authUserId, null, null, 0, 20, "monto,sideways"))
                .isInstanceOf(InvalidQueryParameterException.class);

        verifyNoInteractions(asociacionRepository, versionRepository);
    }

    @Test
    @DisplayName("Expediente propio proyecta campos seguros y omite motivoDesvinculacion / UUIDs internos")
    void expediente_proyectaCamposSegurosY404EnAjeno() {
        when(beneficiarioRepository.findByIdUsuario(authUserId)).thenReturn(Optional.of(beneficiario));
        BeneficiarioExpediente be = new BeneficiarioExpediente(
                5L, beneficiario, expediente, "DEMANDANTE",
                Instant.now().minusSeconds(600), Instant.now().minusSeconds(600), null,
                EstadoAsociacion.ACTIVO, true, "Motivo secreto interno", "Obs interna",
                Instant.now(), staffRegistrador, null, null);

        when(asociacionRepository.findExpedientesVigentesParaBeneficiario(
                eq(7L), any(Instant.class), eq(PageRequest.of(0, 20,
                        Sort.by(Sort.Order.desc("fechaAsociacion"), Sort.Order.desc("idRelacion"))))))
                .thenReturn(new PageImpl<>(List.of(be)));

        PageResponse<MiExpedienteResponse> page = service.listarMisExpedientes(authUserId, 0, 20, null);
        assertThat(page.content()).hasSize(1);
        assertThat(page.content().get(0).numeroExpediente()).isEqualTo("00123-2026-0-AYAC-JR-FA-01");
        assertThat(page.content().get(0).relacionExpediente()).isEqualTo("DEMANDANTE");

        when(asociacionRepository.findExpedienteVigenteParaDetalle(eq(7L), eq(999L), any(Instant.class)))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.obtenerMiExpediente(authUserId, 999L))
                .isInstanceOf(RecursoBeneficiarioNotFoundException.class);
    }

    @Test
    @DisplayName("ALTA_DEPOSITO aprobada acredita versión inicial única; verificado=false y fechaUltimaVerificacion=null incluso si BD tuviera fecha sin origen acreditado")
    void altaDepositoAprobada_acreditaVersionUnicaYNoFalseaVerificacion() {
        when(beneficiarioRepository.findByIdUsuario(authUserId)).thenReturn(Optional.of(beneficiario));
        // Aunque fechaUltimaVerificacion en BD tuviera un Instant sin origen acreditado, no debe reportarse verificado=true ni confiarse
        DepositoJudicial deposito = buildDeposito(50L, Instant.parse("2026-11-23T00:00:00Z"));
        DepositoVersion v1 = buildVersion(500L, deposito, true);

        Instant fechaAprobacion = Instant.parse("2026-11-22T12:00:00Z");
        SolicitudCambio scAlta = new SolicitudCambio(
                80L, deposito, expediente, staffRegistrador, staffValidador,
                TipoCambio.ALTA_DEPOSITO, null, altaPayload(deposito, v1),
                EstadoSolicitud.APROBADA, Instant.parse("2026-11-22T09:00:00Z"), fechaAprobacion,
                null, null, null);
        HistorialDeposito historial = HistorialDeposito.builder()
                .idHistorial(10L)
                .deposito(deposito)
                .idUsuario(staffValidador)
                .idSolicitudCambio(80L)
                .estadoAnterior(null)
                .estadoNuevo("PENDIENTE_PROVEIDO")
                .fechaCambio(fechaAprobacion)
                .observacion("Alta aprobada mediante solicitud #80")
                .build();
        AuditoriaJudicial aud = new AuditoriaJudicial(
                3L, staffValidador, "DEPOSITO_REGISTRADO", "deposito_judicial", "50",
                fechaAprobacion, "{\"idDeposito\":50,\"idSolicitudCambio\":80}", "10.0.0.1");

        when(versionRepository.findVersionVigenteParaBeneficiarioYDeposito(eq(7L), eq(50L), any(Instant.class)))
                .thenReturn(Optional.of(v1));
        when(versionRepository.countVersionesPorDepositoIds(List.of(50L)))
                .thenReturn(List.<Object[]>of(new Object[]{50L, 1L}));
        when(solicitudRepository.findByDepositoIdsAndEstadoAndTiposOrderByValidacionDesc(
                eq(List.of(50L)), eq(EstadoSolicitud.APROBADA), any()))
                .thenReturn(List.of(scAlta));
        when(historialRepository.findByDeposito_IdDepositoIn(List.of(50L)))
                .thenReturn(List.of(historial));
        when(auditoriaRepository.findByEntidadAndIdEntidadInAndAccionInOrderByFechaOperacionDescIdAuditoriaDesc(
                eq("deposito_judicial"), eq(List.of("50")), any()))
                .thenReturn(List.of(aud));
        when(historialRepository.findByDeposito_IdDepositoOrderByFechaCambioAsc(50L))
                .thenReturn(List.of(historial));

        MiDepositoDetalleResponse detalle = service.obtenerMiDeposito(authUserId, 50L);
        assertThat(detalle.idVersionVigente()).isEqualTo(500L);
        assertThat(detalle.fechaUltimaAprobacion()).isEqualTo(fechaAprobacion);
        assertThat(detalle.verificado()).isFalse();
        assertThat(detalle.fechaUltimaVerificacion()).isNull();

        List<MiHistorialDepositoResponse> hist = service.listarMiHistorialDeposito(authUserId, 50L);
        assertThat(hist).hasSize(1);
        assertThat(hist.get(0).estadoNuevo()).isEqualTo("PENDIENTE_PROVEIDO");
        assertThat(hist.get(0).estadoAnterior()).isNull();
    }

    @Test
    @DisplayName("Excluye depósito si solicitud aprobada corresponde a otra versión (v1) distinta a la versión vigente consultada (v2)")
    void solicitudDeOtraVersion_noAcreditaVersionActual() {
        when(beneficiarioRepository.findByIdUsuario(authUserId)).thenReturn(Optional.of(beneficiario));
        DepositoJudicial deposito = buildDeposito(60L, Instant.parse("2026-11-23T00:00:00Z"));
        DepositoVersion v2SinAprobar = buildVersion(602L, deposito, true);

        SolicitudCambio scAltaPrev = new SolicitudCambio(
                90L, deposito, expediente, staffRegistrador, staffValidador,
                TipoCambio.ALTA_DEPOSITO, null, altaPayload(deposito, v2SinAprobar),
                EstadoSolicitud.APROBADA, Instant.now().minusSeconds(1000), Instant.now().minusSeconds(900),
                null, null, null);
        // También existe una modificación aprobada, pero su DEPOSITO_VERSIONADO apunta a idVersion=601 (no a 602!)
        SolicitudCambio scModV1 = new SolicitudCambio(
                91L, deposito, expediente, staffRegistrador, staffValidador,
                TipoCambio.MODIFICACION_DEPOSITO, versionSnapshot(601L), modPayload(v2SinAprobar),
                EstadoSolicitud.APROBADA, Instant.now().minusSeconds(800), Instant.now().minusSeconds(700),
                null, null, null);
        AuditoriaJudicial audModV1 = new AuditoriaJudicial(
                4L, staffValidador, "DEPOSITO_VERSIONADO", "deposito_judicial", "60",
                Instant.now().minusSeconds(700), "{\"idVersion\":601,\"idVersionAnterior\":601,\"idSolicitudCambio\":91}", "10.0.0.1");

        when(versionRepository.findVersionVigenteParaBeneficiarioYDeposito(eq(7L), eq(60L), any(Instant.class)))
                .thenReturn(Optional.of(v2SinAprobar));
        when(versionRepository.countVersionesPorDepositoIds(List.of(60L)))
                .thenReturn(List.<Object[]>of(new Object[]{60L, 2L}));
        when(solicitudRepository.findByDepositoIdsAndEstadoAndTiposOrderByValidacionDesc(
                eq(List.of(60L)), eq(EstadoSolicitud.APROBADA), any()))
                .thenReturn(List.of(scModV1, scAltaPrev));
        when(historialRepository.findByDeposito_IdDepositoIn(List.of(60L)))
                .thenReturn(List.of(HistorialDeposito.builder().deposito(deposito).idSolicitudCambio(91L).build()));
        when(auditoriaRepository.findByEntidadAndIdEntidadInAndAccionInOrderByFechaOperacionDescIdAuditoriaDesc(
                eq("deposito_judicial"), eq(List.of("60")), any()))
                .thenReturn(List.of(audModV1));

        assertThatThrownBy(() -> service.obtenerMiDeposito(authUserId, 60L))
                .isInstanceOf(RecursoBeneficiarioNotFoundException.class);
    }

    @Test
    @DisplayName("Paginación en listarMisDepositos excluye versiones no acreditadas manteniendo totalElements exacto")
    void listarMisDepositos_paginacionExactaConExclusionDeVersionNoAcreditada() {
        when(beneficiarioRepository.findByIdUsuario(authUserId)).thenReturn(Optional.of(beneficiario));

        DepositoJudicial depValido = buildDeposito(71L, null);
        DepositoVersion verValida = buildVersion(711L, depValido, true);
        DepositoJudicial depManipulado = buildDeposito(72L, Instant.now());
        DepositoVersion verManipulada = buildVersion(722L, depManipulado, true);

        Instant fechaAprob = Instant.parse("2026-11-24T12:00:00Z");
        SolicitudCambio scMod = new SolicitudCambio(
                101L, depValido, expediente, staffRegistrador, staffValidador,
                TipoCambio.MODIFICACION_DEPOSITO, versionSnapshot(710L), modPayload(verValida),
                EstadoSolicitud.APROBADA, fechaAprob.minusSeconds(120), fechaAprob, null, null, null);
        SolicitudCambio scModOtro = new SolicitudCambio(
                102L, depManipulado, expediente, staffRegistrador, staffValidador,
                TipoCambio.MODIFICACION_DEPOSITO, versionSnapshot(721L), modPayload(verManipulada),
                EstadoSolicitud.APROBADA, fechaAprob.minusSeconds(120), fechaAprob, null, null, null);

        when(versionRepository.findCandidatosPublicablesParaBeneficiario(
                eq(7L), eq(null), eq(null), any(Instant.class), any(Sort.class)))
                .thenReturn(List.of(verValida, verManipulada));
        when(versionRepository.countVersionesPorDepositoIds(List.of(71L, 72L)))
                .thenReturn(List.of(new Object[]{71L, 2L}, new Object[]{72L, 2L}));
        // TASK-77F: ambos depósitos nacieron de una ALTA oficial; 72 se excluye solo por su MODIFICACION mal vinculada
        SolicitudCambio altaValido = altaAprobada(201L, depValido, verValida, fechaAprob.minusSeconds(7200));
        SolicitudCambio altaManipulado = altaAprobada(202L, depManipulado, verManipulada, fechaAprob.minusSeconds(7200));
        when(solicitudRepository.findByDepositoIdsAndEstadoAndTiposOrderByValidacionDesc(
                eq(List.of(71L, 72L)), eq(EstadoSolicitud.APROBADA), any()))
                .thenReturn(List.of(scMod, scModOtro, altaValido, altaManipulado));
        when(historialRepository.findByDeposito_IdDepositoIn(List.of(71L, 72L)))
                .thenReturn(List.of(
                        historialDe(depValido, 201L),
                        historialDe(depManipulado, 202L),
                        HistorialDeposito.builder().deposito(depValido).idSolicitudCambio(101L).build(),
                        HistorialDeposito.builder().deposito(depManipulado).idSolicitudCambio(102L).build()));
        when(auditoriaRepository.findByEntidadAndIdEntidadInAndAccionInOrderByFechaOperacionDescIdAuditoriaDesc(
                eq("deposito_judicial"), eq(List.of("71", "72")), any()))
                .thenReturn(List.of(
                        auditoriaAlta(11L, depValido, 201L, fechaAprob.minusSeconds(7200)),
                        auditoriaAlta(12L, depManipulado, 202L, fechaAprob.minusSeconds(7200)),
                        new AuditoriaJudicial(1L, staffValidador, "DEPOSITO_VERSIONADO", "deposito_judicial", "71",
                                fechaAprob, "{\"idVersion\":711,\"idVersionAnterior\":710,\"idSolicitudCambio\":101}", "10.0.0.1"),
                        // Apunta a versión anterior 721 y NO a 722
                        new AuditoriaJudicial(2L, staffValidador, "DEPOSITO_VERSIONADO", "deposito_judicial", "72",
                                fechaAprob, "{\"idVersion\":721,\"idVersionAnterior\":721,\"idSolicitudCambio\":102}", "10.0.0.1")));

        PageResponse<MiDepositoResumenResponse> res = service.listarMisDepositos(authUserId, null, null, 0, 10, null);
        assertThat(res.totalElements()).isEqualTo(1L);
        assertThat(res.content()).hasSize(1);
        assertThat(res.content().get(0).idDeposito()).isEqualTo(71L);
        assertThat(res.content().get(0).verificado()).isFalse();
        assertThat(res.content().get(0).fechaUltimaVerificacion()).isNull();
    }

    @Test
    @DisplayName("prepararDatosReporte: genera ReportePdfData con depósitos publicados y totales calculados por moneda")
    void prepararDatosReporte_exitoso() {
        // TASK-77F: 2 evidencias por tipo (ALTA oficial + MODIFICACION); el límite exacto no debe excederse
        ReflectionTestUtils.setField(service, "maxReporteEvidenciasRelacionadas", 2);
        when(beneficiarioRepository.findByIdUsuario(authUserId)).thenReturn(Optional.of(beneficiario));

        DepositoJudicial depValido = buildDeposito(71L, null);
        DepositoVersion verValida = buildVersion(711L, depValido, true);

        Instant fechaAprob = Instant.parse("2026-11-24T12:00:00Z");
        SolicitudCambio scMod = new SolicitudCambio(
                101L, depValido, expediente, staffRegistrador, staffValidador,
                TipoCambio.MODIFICACION_DEPOSITO, versionSnapshot(710L), modPayload(verValida),
                EstadoSolicitud.APROBADA, fechaAprob.minusSeconds(120), fechaAprob, null, null, null);

        when(versionRepository.findCandidatosReportePaginados(
                eq(7L), eq(null), any(Instant.class), any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(List.of(verValida));
        when(versionRepository.findDepositoIdsConMultiplesVersiones(List.of(71L))).thenReturn(List.of(71L));
        when(solicitudRepository.findReporteEvidenciasAprobadasPaginadas(
                eq(List.of(71L)), eq(EstadoSolicitud.APROBADA), any(),
                any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(List.of(scMod, altaAprobada(201L, depValido, verValida, fechaAprob.minusSeconds(7200))));
        when(historialRepository.findByDeposito_IdDepositoIn(
                eq(List.of(71L)), any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(List.of(historialDe(depValido, 201L),
                        HistorialDeposito.builder().deposito(depValido).idSolicitudCambio(101L).build()));
        when(auditoriaRepository.findByEntidadAndIdEntidadInAndAccionIn(
                eq("deposito_judicial"), eq(List.of("71")), any(),
                any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(List.of(auditoriaAlta(11L, depValido, 201L, fechaAprob.minusSeconds(7200)),
                        new AuditoriaJudicial(1L, staffValidador, "DEPOSITO_VERSIONADO", "deposito_judicial", "71",
                        fechaAprob, "{\"idVersion\":711,\"idVersionAnterior\":710,\"idSolicitudCambio\":101}", "10.0.0.1")));

        pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfData data = service.prepararDatosReporte(authUserId, null);

        assertThat(data).isNotNull();
        assertThat(data.beneficiarioNombreCompleto()).isEqualTo(beneficiario.getNombres() + " " + beneficiario.getApellidos());
        assertThat(data.beneficiarioTipoDocumento()).isEqualTo("DNI");
        assertThat(data.beneficiarioNumeroDocumento()).isEqualTo(beneficiario.getDni());
        assertThat(data.ambitoConsulta()).isEqualTo("Todos los expedientes asignados");
        assertThat(data.items()).hasSize(1);
        assertThat(data.items().get(0).idDeposito()).isEqualTo(71L);
        assertThat(data.items().get(0).numeroDeposito()).isEqualTo(depValido.getNumeroDeposito());
        assertThat(data.items().get(0).moneda()).isEqualTo("PEN");
        assertThat(data.items().get(0).monto()).isEqualByComparingTo(depValido.getMonto());
        assertThat(data.totalesPorMoneda()).containsEntry("PEN", depValido.getMonto());
    }

    @Test
    @DisplayName("prepararDatosReporte: consulta límite+1 de evidencias y rechaza el conjunto completo")
    void prepararDatosReporte_excedeLimiteEvidencias_noTruncaAcreditacion() {
        ReflectionTestUtils.setField(service, "maxReporteEvidenciasRelacionadas", 2);
        when(beneficiarioRepository.findByIdUsuario(authUserId)).thenReturn(Optional.of(beneficiario));
        DepositoJudicial deposito = buildDeposito(88L, null);
        DepositoVersion version = buildVersion(881L, deposito, true);
        when(versionRepository.findCandidatosReportePaginados(
                eq(7L), eq(null), any(Instant.class), any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(List.of(version));
        when(versionRepository.findDepositoIdsConMultiplesVersiones(List.of(88L))).thenReturn(List.of());
        when(solicitudRepository.findReporteEvidenciasAprobadasPaginadas(
                eq(List.of(88L)), eq(EstadoSolicitud.APROBADA), any(),
                any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(List.of(mock(SolicitudCambio.class), mock(SolicitudCambio.class), mock(SolicitudCambio.class)));

        assertThatThrownBy(() -> service.prepararDatosReporte(authUserId, null))
                .isInstanceOf(ReporteLimiteExcedidoException.class);

        org.mockito.ArgumentCaptor<org.springframework.data.domain.Pageable> pageable =
                org.mockito.ArgumentCaptor.forClass(org.springframework.data.domain.Pageable.class);
        verify(solicitudRepository).findReporteEvidenciasAprobadasPaginadas(
                eq(List.of(88L)), eq(EstadoSolicitud.APROBADA), any(), pageable.capture());
        assertThat(pageable.getValue().getPageSize()).isEqualTo(3);
        verifyNoInteractions(historialRepository, auditoriaRepository);
    }

    // ── TASK-77F (P0-1): la publicación exige una ALTA_DEPOSITO oficial aprobada con cuatro ojos ──────────

    @Test
    @DisplayName("TASK-77F: alta directa histórica + MODIFICACION aprobada y bien vinculada NO se publica en listado, detalle, historial ni PDF")
    void altaDirectaHistoricaConModificacionAprobada_noSePublicaEnNingunaRuta() {
        when(beneficiarioRepository.findByIdUsuario(authUserId)).thenReturn(Optional.of(beneficiario));
        DepositoJudicial legado = buildDeposito(73L, null);
        DepositoVersion v2 = buildVersion(731L, legado, true);
        Instant fechaAprob = Instant.parse("2026-11-25T12:00:00Z");

        SolicitudCambio modAprobada = new SolicitudCambio(
                301L, legado, expediente, staffRegistrador, staffValidador,
                TipoCambio.MODIFICACION_DEPOSITO, versionSnapshot(730L), modPayload(v2),
                EstadoSolicitud.APROBADA, fechaAprob.minusSeconds(120), fechaAprob, null, null, null);
        HistorialDeposito histMod = historialDe(legado, 301L);
        // Auditoría del alta directa retirada: DEPOSITO_REGISTRADO sin solicitud ALTA asociada
        AuditoriaJudicial audAltaDirecta = new AuditoriaJudicial(
                20L, staffRegistrador, "DEPOSITO_REGISTRADO", "deposito_judicial", "73",
                fechaAprob.minusSeconds(86400), "{\"numero\":\"DEP-2026-73\",\"monto\":1250.00}", "10.0.0.1");
        AuditoriaJudicial audVersionado = new AuditoriaJudicial(
                21L, staffValidador, "DEPOSITO_VERSIONADO", "deposito_judicial", "73",
                fechaAprob, "{\"idVersion\":731,\"idVersionAnterior\":730,\"idSolicitudCambio\":301}", "10.0.0.1");

        // Listado, detalle e historial (evidencias completas)
        when(versionRepository.findCandidatosPublicablesParaBeneficiario(
                eq(7L), eq(null), eq(null), any(Instant.class), any(Sort.class)))
                .thenReturn(List.of(v2));
        when(versionRepository.findVersionVigenteParaBeneficiarioYDeposito(eq(7L), eq(73L), any(Instant.class)))
                .thenReturn(Optional.of(v2));
        when(versionRepository.countVersionesPorDepositoIds(List.of(73L)))
                .thenReturn(List.<Object[]>of(new Object[]{73L, 2L}));
        when(solicitudRepository.findByDepositoIdsAndEstadoAndTiposOrderByValidacionDesc(
                eq(List.of(73L)), eq(EstadoSolicitud.APROBADA), any()))
                .thenReturn(List.of(modAprobada));
        when(historialRepository.findByDeposito_IdDepositoIn(List.of(73L))).thenReturn(List.of(histMod));
        when(auditoriaRepository.findByEntidadAndIdEntidadInAndAccionInOrderByFechaOperacionDescIdAuditoriaDesc(
                eq("deposito_judicial"), eq(List.of("73")), any()))
                .thenReturn(List.of(audVersionado, audAltaDirecta));

        // PDF (evidencias paginadas)
        when(versionRepository.findCandidatosReportePaginados(
                eq(7L), eq(null), any(Instant.class), any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(List.of(v2));
        when(versionRepository.findDepositoIdsConMultiplesVersiones(List.of(73L))).thenReturn(List.of(73L));
        when(solicitudRepository.findReporteEvidenciasAprobadasPaginadas(
                eq(List.of(73L)), eq(EstadoSolicitud.APROBADA), any(),
                any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(List.of(modAprobada));
        when(historialRepository.findByDeposito_IdDepositoIn(
                eq(List.of(73L)), any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(List.of(histMod));
        when(auditoriaRepository.findByEntidadAndIdEntidadInAndAccionIn(
                eq("deposito_judicial"), eq(List.of("73")), any(),
                any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(List.of(audVersionado, audAltaDirecta));

        PageResponse<MiDepositoResumenResponse> listado = service.listarMisDepositos(authUserId, null, null, 0, 10, null);
        assertThat(listado.totalElements()).isZero();
        assertThat(listado.content()).isEmpty();

        assertThatThrownBy(() -> service.obtenerMiDeposito(authUserId, 73L))
                .isInstanceOf(RecursoBeneficiarioNotFoundException.class);
        assertThatThrownBy(() -> service.listarMiHistorialDeposito(authUserId, 73L))
                .isInstanceOf(RecursoBeneficiarioNotFoundException.class);

        pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfData pdf = service.prepararDatosReporte(authUserId, null);
        assertThat(pdf.items()).isEmpty();
        assertThat(pdf.totalesPorMoneda()).isEmpty();
    }

    @Test
    @DisplayName("TASK-77F: depósito de versión única sin ALTA aprobada (alta directa) no se publica aunque tenga auditoría DEPOSITO_REGISTRADO")
    void depositoSinAltaAprobada_noSePublica() {
        when(beneficiarioRepository.findByIdUsuario(authUserId)).thenReturn(Optional.of(beneficiario));
        DepositoJudicial directo = buildDeposito(75L, null);
        DepositoVersion v1 = buildVersion(751L, directo, true);
        AuditoriaJudicial audAltaDirecta = new AuditoriaJudicial(
                30L, staffRegistrador, "DEPOSITO_REGISTRADO", "deposito_judicial", "75",
                Instant.parse("2026-11-21T10:00:00Z"), "{\"numero\":\"DEP-2026-75\",\"monto\":1250.00}", "10.0.0.1");

        stubDetalleVersionUnica(directo, v1, List.of(),
                List.of(HistorialDeposito.builder().deposito(directo).build()), List.of(audAltaDirecta));

        assertThatThrownBy(() -> service.obtenerMiDeposito(authUserId, 75L))
                .isInstanceOf(RecursoBeneficiarioNotFoundException.class);
    }

    @Test
    @DisplayName("TASK-77F: solo una ALTA oficial (aprobada, cuatro ojos, historial, auditoría y payload del mismo depósito) publica la versión única")
    void altaNoAcreditada_noSePublica_yControlPositivoSiPublica() {
        when(beneficiarioRepository.findByIdUsuario(authUserId)).thenReturn(Optional.of(beneficiario));
        DepositoJudicial deposito = buildDeposito(74L, null);
        DepositoVersion v1 = buildVersion(741L, deposito, true);
        Instant fechaAprob = Instant.parse("2026-11-26T12:00:00Z");
        SolicitudCambio altaOk = altaAprobada(401L, deposito, v1, fechaAprob);
        HistorialDeposito histOk = historialDe(deposito, 401L);
        AuditoriaJudicial audOk = auditoriaAlta(40L, deposito, 401L, fechaAprob);

        // Control positivo: la ALTA oficial completa publica el depósito
        stubDetalleVersionUnica(deposito, v1, List.of(altaOk), List.of(histOk), List.of(audOk));
        assertThat(service.obtenerMiDeposito(authUserId, 74L).fechaUltimaAprobacion()).isEqualTo(fechaAprob);

        SolicitudCambio altaRechazada = new SolicitudCambio(
                401L, deposito, expediente, staffRegistrador, staffValidador,
                TipoCambio.ALTA_DEPOSITO, null, altaPayload(deposito, v1),
                EstadoSolicitud.RECHAZADA, fechaAprob.minusSeconds(3600), fechaAprob, null, null, null);
        SolicitudCambio altaAutoaprobada = new SolicitudCambio(
                401L, deposito, expediente, staffRegistrador, staffRegistrador,
                TipoCambio.ALTA_DEPOSITO, null, altaPayload(deposito, v1),
                EstadoSolicitud.APROBADA, fechaAprob.minusSeconds(3600), fechaAprob, null, null, null);
        SolicitudCambio altaMontoDistinto = new SolicitudCambio(
                401L, deposito, expediente, staffRegistrador, staffValidador,
                TipoCambio.ALTA_DEPOSITO, null, altaPayload(deposito, withMonto(v1, "9999.00")),
                EstadoSolicitud.APROBADA, fechaAprob.minusSeconds(3600), fechaAprob, null, null, null);
        SolicitudCambio segundaAltaOk = altaAprobada(402L, deposito, v1, fechaAprob);
        AuditoriaJudicial audOtroDeposito = new AuditoriaJudicial(41L, staffValidador, "DEPOSITO_REGISTRADO",
                "deposito_judicial", "74", fechaAprob, "{\"idDeposito\":999,\"idSolicitudCambio\":401}", "10.0.0.1");

        record Caso(String nombre, List<SolicitudCambio> sols, List<HistorialDeposito> hist, List<AuditoriaJudicial> aud) {}
        List<Caso> casos = List.of(
                new Caso("ALTA rechazada", List.of(altaRechazada), List.of(histOk), List.of(audOk)),
                new Caso("ALTA autoaprobada (registra = valida)", List.of(altaAutoaprobada), List.of(histOk), List.of(audOk)),
                new Caso("ALTA sin historial vinculado", List.of(altaOk), List.of(historialDe(deposito, 999L)), List.of(audOk)),
                new Caso("ALTA sin auditoría DEPOSITO_REGISTRADO", List.of(altaOk), List.of(histOk), List.of()),
                new Caso("Auditoría DEPOSITO_REGISTRADO de otro depósito", List.of(altaOk), List.of(histOk), List.of(audOtroDeposito)),
                new Caso("Payload de la ALTA con monto distinto al depósito", List.of(altaMontoDistinto), List.of(histOk), List.of(audOk)),
                new Caso("Dos ALTA acreditadas para el mismo depósito (falla cerrada)", List.of(altaOk, segundaAltaOk),
                        List.of(histOk, historialDe(deposito, 402L)), List.of(audOk, auditoriaAlta(42L, deposito, 402L, fechaAprob))));

        for (Caso caso : casos) {
            stubDetalleVersionUnica(deposito, v1, caso.sols(), caso.hist(), caso.aud());
            assertThatThrownBy(() -> service.obtenerMiDeposito(authUserId, 74L))
                    .as(caso.nombre())
                    .isInstanceOf(RecursoBeneficiarioNotFoundException.class);
        }
    }

    private DepositoVersion withMonto(DepositoVersion base, String monto) {
        return DepositoVersion.builder()
                .idVersion(base.getIdVersion())
                .deposito(base.getDeposito())
                .numeroDeposito(base.getNumeroDeposito())
                .depositante(base.getDepositante())
                .moneda(base.getMoneda())
                .monto(new BigDecimal(monto))
                .organoJurisdiccional(base.getOrganoJurisdiccional())
                .secretario(base.getSecretario())
                .demandante(base.getDemandante())
                .demandado(base.getDemandado())
                .motivoDeposito(base.getMotivoDeposito())
                .esVigente(base.isEsVigente())
                .build();
    }

    private void stubDetalleVersionUnica(DepositoJudicial d, DepositoVersion v,
                                         List<SolicitudCambio> aprobadas,
                                         List<HistorialDeposito> historiales,
                                         List<AuditoriaJudicial> auditorias) {
        Long id = d.getIdDeposito();
        when(versionRepository.findVersionVigenteParaBeneficiarioYDeposito(eq(7L), eq(id), any(Instant.class)))
                .thenReturn(Optional.of(v));
        when(versionRepository.countVersionesPorDepositoIds(List.of(id)))
                .thenReturn(List.<Object[]>of(new Object[]{id, 1L}));
        when(solicitudRepository.findByDepositoIdsAndEstadoAndTiposOrderByValidacionDesc(
                eq(List.of(id)), eq(EstadoSolicitud.APROBADA), any()))
                .thenReturn(aprobadas);
        when(historialRepository.findByDeposito_IdDepositoIn(List.of(id))).thenReturn(historiales);
        when(auditoriaRepository.findByEntidadAndIdEntidadInAndAccionInOrderByFechaOperacionDescIdAuditoriaDesc(
                eq("deposito_judicial"), eq(List.of(String.valueOf(id))), any()))
                .thenReturn(auditorias);
    }
}
