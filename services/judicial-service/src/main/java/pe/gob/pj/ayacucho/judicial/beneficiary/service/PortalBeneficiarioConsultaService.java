package pe.gob.pj.ayacucho.judicial.beneficiary.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.judicial.audit.domain.AuditoriaJudicial;
import pe.gob.pj.ayacucho.judicial.audit.repository.AuditoriaJudicialRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiDepositoDetalleResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiDepositoResumenResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.MiHistorialDepositoResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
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
import pe.gob.pj.ayacucho.judicial.report.service.ReporteLimiteExcedidoException;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNoVinculadoException;
import pe.gob.pj.ayacucho.judicial.shared.exception.InvalidQueryParameterException;
import pe.gob.pj.ayacucho.judicial.shared.exception.RecursoBeneficiarioNotFoundException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Servicio de consulta autónoma de expedientes y depósitos judiciales para el beneficiario autenticado.
 * <p>
 * Garantiza:
 * <ul>
 *   <li>Titularidad derivada exclusivamente del {@code sub} del JWT validado ({@code beneficiario.id_usuario}).</li>
 *   <li>Vigencia procesal estricta en {@code beneficiario_expediente} ({@code ACTIVO}, {@code autorizado=true} y rango temporal).</li>
 *   <li>Aislamiento co-beneficiario mediante coincidencia exacta {@code deposito_judicial.id_beneficiario}.</li>
 *   <li>Acreditación inequívoca de publicación ligando solicitud {@code APROBADA} (four-eyes), depósito y la {@link DepositoVersion}
 *       vigente consultada (excluyendo registros unilaterales de {@code DepositoService.registrar} o versiones sin vínculo aprobado).
 *       Requisito previo común a listado, detalle, historial y PDF (TASK-77F): exactamente una {@code ALTA_DEPOSITO}
 *       aprobada con cuatro ojos y vinculada al depósito; una {@code MODIFICACION_DEPOSITO} aprobada nunca la sustituye.</li>
 *   <li>Transparencia de verificación: dado que ningún flujo de producción acredita actualmente {@code fecha_ultima_verificacion},
 *       no se acepta una fecha no nula sin origen acreditado y se informa {@code verificado=false}, {@code fechaUltimaVerificacion=null}.</li>
 * </ul>
 * Cada consulta corre en una transacción de solo lectura {@code REPEATABLE READ}: la versión vigente y su acreditación
 * se leen con varias sentencias, y todas deben ver la misma instantánea. Con {@code READ COMMITTED}, una aprobación
 * confirmada entre ambas lecturas hacía que la versión anterior no pudiera acreditarse y el portal respondía 404.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class PortalBeneficiarioConsultaService {

    @Value("${app.reportes.pdf.max-candidatos:2500}")
    private int maxReporteCandidatos = 2500;

    @Value("${app.reportes.pdf.max-registros:500}")
    private int maxReporteRegistros = 500;

    @Value("${app.reportes.pdf.max-evidencias-relacionadas:25000}")
    private int maxReporteEvidenciasRelacionadas = 25000;

    private static final String ENTIDAD_DEPOSITO = "deposito_judicial";
    private static final String ACCION_DEPOSITO_REGISTRADO = "DEPOSITO_REGISTRADO";
    private static final String ACCION_DEPOSITO_VERSIONADO = "DEPOSITO_VERSIONADO";

    private static final Set<TipoCambio> TIPOS_PUBLICACION = Set.of(
            TipoCambio.ALTA_DEPOSITO,
            TipoCambio.MODIFICACION_DEPOSITO);
    private static final Set<String> ACCIONES_AUDITORIA_PUBLICACION = Set.of(
            ACCION_DEPOSITO_REGISTRADO,
            ACCION_DEPOSITO_VERSIONADO);
    private static final Set<String> CAMPOS_MODIFICACION_PUBLICABLES = Set.of(
            "accion", "organoJurisdiccional", "secretario", "demandante", "demandado",
            "motivoDeposito", "motivoCambio", "proveidoArchivoUuid", "proveidoHashSha256");

    private static final Map<String, String> EXPEDIENTE_SORT_FIELDS = Map.of(
            "fechaAsociacion", "fechaAsociacion",
            "numeroExpediente", "expediente.numeroExpediente",
            "anio", "expediente.anio",
            "estado", "expediente.estado"
    );

    private static final Map<String, String> DEPOSITO_SORT_FIELDS = Map.of(
            "creadoEn", "deposito.creadoEn",
            "fechaEmision", "deposito.fechaEmision",
            "numeroDeposito", "deposito.numeroDeposito",
            "monto", "deposito.monto",
            "estadoDeposito", "deposito.estadoDeposito"
    );

    private final BeneficiarioRepository beneficiarioRepository;
    private final BeneficiarioExpedienteRepository asociacionRepository;
    private final DepositoVersionRepository versionRepository;
    private final SolicitudCambioRepository solicitudRepository;
    private final HistorialDepositoRepository historialRepository;
    private final AuditoriaJudicialRepository auditoriaRepository;
    private final ObjectMapper objectMapper;

    public PortalBeneficiarioConsultaService(
            BeneficiarioRepository beneficiarioRepository,
            BeneficiarioExpedienteRepository asociacionRepository,
            DepositoVersionRepository versionRepository,
            SolicitudCambioRepository solicitudRepository,
            HistorialDepositoRepository historialRepository,
            AuditoriaJudicialRepository auditoriaRepository,
            ObjectMapper objectMapper) {
        this.beneficiarioRepository = beneficiarioRepository;
        this.asociacionRepository = asociacionRepository;
        this.versionRepository = versionRepository;
        this.solicitudRepository = solicitudRepository;
        this.historialRepository = historialRepository;
        this.auditoriaRepository = auditoriaRepository;
        this.objectMapper = objectMapper;
    }

    public PageResponse<MiExpedienteResponse> listarMisExpedientes(
            UUID idUsuarioAutenticado,
            int page,
            int size,
            String sortParam) {
        Beneficiario beneficiario = requireBeneficiarioVinculado(idUsuarioAutenticado);
        Sort sort = parseSort(sortParam, EXPEDIENTE_SORT_FIELDS, "fechaAsociacion", Sort.Direction.DESC, "idRelacion");
        Page<BeneficiarioExpediente> resultado = asociacionRepository.findExpedientesVigentesParaBeneficiario(
                beneficiario.getIdBeneficiario(),
                Instant.now(),
                PageRequest.of(page, size, sort));
        return PageResponse.from(resultado.map(MiExpedienteResponse::from));
    }

    public MiExpedienteResponse obtenerMiExpediente(UUID idUsuarioAutenticado, Long idExpediente) {
        Beneficiario beneficiario = requireBeneficiarioVinculado(idUsuarioAutenticado);
        BeneficiarioExpediente asociacion = asociacionRepository
                .findExpedienteVigenteParaDetalle(beneficiario.getIdBeneficiario(), idExpediente, Instant.now())
                .orElseThrow(RecursoBeneficiarioNotFoundException::new);
        return MiExpedienteResponse.from(asociacion);
    }

    public PageResponse<MiDepositoResumenResponse> listarMisDepositos(
            UUID idUsuarioAutenticado,
            Long idExpedienteFiltro,
            EstadoDeposito estadoFiltro,
            int page,
            int size,
            String sortParam) {
        Beneficiario beneficiario = requireBeneficiarioVinculado(idUsuarioAutenticado);
        Sort sort = parseSort(sortParam, DEPOSITO_SORT_FIELDS, "creadoEn", Sort.Direction.DESC, "deposito.idDeposito");

        List<DepositoVersion> candidatos = versionRepository.findCandidatosPublicablesParaBeneficiario(
                beneficiario.getIdBeneficiario(),
                idExpedienteFiltro,
                estadoFiltro,
                Instant.now(),
                sort);

        List<PublicacionAcreditada> acreditados = acreditarPublicacionesEnLote(candidatos);
        int totalElements = acreditados.size();
        int totalPages = size > 0 ? (int) Math.ceil((double) totalElements / size) : 0;
        int fromIndex = Math.min(page * size, totalElements);
        int toIndex = Math.min(fromIndex + size, totalElements);

        List<MiDepositoResumenResponse> content = acreditados.subList(fromIndex, toIndex).stream()
                .map(p -> MiDepositoResumenResponse.from(
                        p.version(),
                        p.fechaUltimaAprobacion(),
                        false,
                        null))
                .toList();

        boolean first = page == 0;
        boolean last = totalPages == 0 || page >= totalPages - 1;
        return new PageResponse<>(content, page, size, totalElements, totalPages, first, last);
    }

    public MiDepositoDetalleResponse obtenerMiDeposito(UUID idUsuarioAutenticado, Long idDeposito) {
        PublicacionAcreditada publicacion = obtenerPublicacionAcreditadaPropia(idUsuarioAutenticado, idDeposito);
        return MiDepositoDetalleResponse.from(
                publicacion.version(),
                publicacion.fechaUltimaAprobacion(),
                false,
                null);
    }

    public List<MiHistorialDepositoResponse> listarMiHistorialDeposito(UUID idUsuarioAutenticado, Long idDeposito) {
        PublicacionAcreditada publicacion = obtenerPublicacionAcreditadaPropia(idUsuarioAutenticado, idDeposito);
        return historialRepository.findByDeposito_IdDepositoOrderByFechaCambioAsc(
                        publicacion.version().getDeposito().getIdDeposito())
                .stream()
                .map(MiHistorialDepositoResponse::from)
                .toList();
    }

    public pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfData prepararDatosReporte(
            UUID idUsuarioAutenticado,
            Long idExpedienteFiltro) {
        Beneficiario beneficiario = requireBeneficiarioVinculado(idUsuarioAutenticado);

        String ambitoConsulta = "Todos los expedientes asignados";
        if (idExpedienteFiltro != null) {
            BeneficiarioExpediente asociacion = asociacionRepository
                    .findExpedienteVigenteParaDetalle(beneficiario.getIdBeneficiario(), idExpedienteFiltro, Instant.now())
                    .orElseThrow(RecursoBeneficiarioNotFoundException::new);
            ambitoConsulta = "Expediente N° " + asociacion.getExpediente().getNumeroExpediente();
        }

        Sort sort = Sort.by(Sort.Direction.DESC, "creadoEn")
                .and(Sort.by(Sort.Direction.DESC, "idVersion"));
        List<DepositoVersion> candidatos = versionRepository.findCandidatosReportePaginados(
                beneficiario.getIdBeneficiario(),
                idExpedienteFiltro,
                Instant.now(),
                PageRequest.of(0, maxReporteCandidatos + 1, sort));
        if (candidatos.size() > maxReporteCandidatos) {
            throw new ReporteLimiteExcedidoException();
        }

        List<PublicacionAcreditada> acreditados = acreditarPublicacionesEnLote(
                candidatos, maxReporteEvidenciasRelacionadas);
        if (acreditados.size() > maxReporteRegistros) {
            throw new ReporteLimiteExcedidoException();
        }

        Map<String, BigDecimal> totales = new HashMap<>();
        List<pe.gob.pj.ayacucho.judicial.report.dto.ReporteDepositoItem> items = new ArrayList<>();

        for (PublicacionAcreditada p : acreditados) {
            DepositoVersion v = p.version();
            DepositoJudicial d = v.getDeposito();

            items.add(new pe.gob.pj.ayacucho.judicial.report.dto.ReporteDepositoItem(
                    d.getIdDeposito(),
                    d.getNumeroDeposito(),
                    d.getMonto(),
                    d.getMoneda(),
                    d.getDepositante(),
                    d.getFechaEmision(),
                    d.getExpediente().getNumeroExpediente(),
                    v.getOrganoJurisdiccional(),
                    v.getSecretario(),
                    v.getIdVersion(),
                    d.getEstadoDeposito().name()
            ));

            if (d.getMoneda() != null && d.getMonto() != null) {
                totales.merge(d.getMoneda(), d.getMonto(), BigDecimal::add);
            }
        }

        String nombreCompleto = (beneficiario.getNombres() != null ? beneficiario.getNombres() : "")
                + (beneficiario.getApellidos() != null ? " " + beneficiario.getApellidos() : "");

        return new pe.gob.pj.ayacucho.judicial.report.dto.ReportePdfData(
                nombreCompleto.trim(),
                "DNI",
                beneficiario.getDni(),
                ambitoConsulta,
                idExpedienteFiltro,
                Instant.now(),
                items,
                totales
        );
    }

    private PublicacionAcreditada obtenerPublicacionAcreditadaPropia(UUID idUsuarioAutenticado, Long idDeposito) {
        Beneficiario beneficiario = requireBeneficiarioVinculado(idUsuarioAutenticado);
        DepositoVersion version = versionRepository
                .findVersionVigenteParaBeneficiarioYDeposito(
                        beneficiario.getIdBeneficiario(),
                        idDeposito,
                        Instant.now())
                .orElseThrow(RecursoBeneficiarioNotFoundException::new);

        List<PublicacionAcreditada> acreditados = acreditarPublicacionesEnLote(List.of(version));
        if (acreditados.isEmpty()) {
            throw new RecursoBeneficiarioNotFoundException();
        }
        return acreditados.get(0);
    }

    private Beneficiario requireBeneficiarioVinculado(UUID idUsuarioAutenticado) {
        if (idUsuarioAutenticado == null) {
            throw new BeneficiarioNoVinculadoException();
        }
        return beneficiarioRepository.findByIdUsuario(idUsuarioAutenticado)
                .orElseThrow(BeneficiarioNoVinculadoException::new);
    }

    /**
     * Valida en lote que cada {@link DepositoVersion} vigente cuente con acreditación inequívoca
     * de publicación vinculada a una {@link SolicitudCambio} {@code APROBADA} con cuatro ojos válido.
     * Si no puede demostrarse la relación solicitud <-> depósito <-> versión, aplica exclusión.
     */
    private List<PublicacionAcreditada> acreditarPublicacionesEnLote(List<DepositoVersion> candidatos) {
        return acreditarPublicacionesEnLote(candidatos, null);
    }

    private List<PublicacionAcreditada> acreditarPublicacionesEnLote(
            List<DepositoVersion> candidatos, Integer maxEvidenciasRelacionadas) {
        if (candidatos.isEmpty()) {
            return List.of();
        }

        List<Long> depositoIds = candidatos.stream()
                .map(v -> v.getDeposito().getIdDeposito())
                .distinct()
                .toList();
        List<String> depositoIdStrings = depositoIds.stream().map(String::valueOf).toList();

        Map<Long, Long> versionCounts = new HashMap<>();
        if (maxEvidenciasRelacionadas == null) {
            for (Object[] row : versionRepository.countVersionesPorDepositoIds(depositoIds)) {
                versionCounts.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
            }
        } else {
            // Publication only distinguishes a unique initial version from multiple versions.
            // EXISTS stops after finding a second indexed version instead of counting all history.
            depositoIds.forEach(id -> versionCounts.put(id, 1L));
            for (Long idDepositoConVersionesMultiples :
                    versionRepository.findDepositoIdsConMultiplesVersiones(depositoIds)) {
                versionCounts.put(idDepositoConVersionesMultiples, 2L);
            }
        }

        Map<Long, List<SolicitudCambio>> solicitudesPorDeposito = new HashMap<>();
        List<SolicitudCambio> solicitudes = maxEvidenciasRelacionadas == null
                ? solicitudRepository.findByDepositoIdsAndEstadoAndTiposOrderByValidacionDesc(
                        depositoIds, EstadoSolicitud.APROBADA, TIPOS_PUBLICACION)
                : solicitudRepository.findReporteEvidenciasAprobadasPaginadas(
                        depositoIds, EstadoSolicitud.APROBADA, TIPOS_PUBLICACION,
                        PageRequest.of(0, maxEvidenciasRelacionadas + 1));
        validarLimiteEvidencias(solicitudes, maxEvidenciasRelacionadas);
        for (SolicitudCambio sc : solicitudes) {
            if (sc.getDeposito() != null && sc.getDeposito().getIdDeposito() != null) {
                solicitudesPorDeposito
                        .computeIfAbsent(sc.getDeposito().getIdDeposito(), k -> new ArrayList<>())
                        .add(sc);
            }
        }

        Map<Long, Set<Long>> historialSolicitudesPorDeposito = new HashMap<>();
        List<HistorialDeposito> historiales = maxEvidenciasRelacionadas == null
                ? historialRepository.findByDeposito_IdDepositoIn(depositoIds)
                : historialRepository.findByDeposito_IdDepositoIn(depositoIds,
                        PageRequest.of(0, maxEvidenciasRelacionadas + 1,
                                Sort.by(Sort.Direction.ASC, "idHistorial")));
        validarLimiteEvidencias(historiales, maxEvidenciasRelacionadas);
        for (HistorialDeposito h : historiales) {
            if (h.getDeposito() != null && h.getDeposito().getIdDeposito() != null && h.getIdSolicitudCambio() != null) {
                historialSolicitudesPorDeposito
                        .computeIfAbsent(h.getDeposito().getIdDeposito(), k -> new HashSet<>())
                        .add(h.getIdSolicitudCambio());
            }
        }

        Map<Long, List<AuditoriaJudicial>> auditoriasPorDeposito = new HashMap<>();
        List<AuditoriaJudicial> auditoriaRecords = maxEvidenciasRelacionadas == null
                ? auditoriaRepository.findByEntidadAndIdEntidadInAndAccionInOrderByFechaOperacionDescIdAuditoriaDesc(
                        ENTIDAD_DEPOSITO, depositoIdStrings, ACCIONES_AUDITORIA_PUBLICACION)
                : auditoriaRepository.findByEntidadAndIdEntidadInAndAccionIn(
                        ENTIDAD_DEPOSITO, depositoIdStrings, ACCIONES_AUDITORIA_PUBLICACION,
                        PageRequest.of(0, maxEvidenciasRelacionadas + 1,
                                Sort.by(Sort.Direction.DESC, "fechaOperacion")
                                        .and(Sort.by(Sort.Direction.DESC, "idAuditoria"))));
        validarLimiteEvidencias(auditoriaRecords, maxEvidenciasRelacionadas);
        for (AuditoriaJudicial aud : auditoriaRecords) {
            Long idDep = parseLongSafely(aud.getIdEntidad());
            if (idDep != null) {
                auditoriasPorDeposito.computeIfAbsent(idDep, k -> new ArrayList<>()).add(aud);
            }
        }

        List<PublicacionAcreditada> result = new ArrayList<>();
        for (DepositoVersion version : candidatos) {
            DepositoJudicial deposito = version.getDeposito();
            Long idDeposito = deposito.getIdDeposito();
            if (!version.isEsVigente() || !esFinancieramenteConsistente(deposito, version)) {
                continue;
            }

            List<SolicitudCambio> aprobadas = solicitudesPorDeposito.getOrDefault(idDeposito, List.of());
            Set<Long> historialesSolicitud = historialSolicitudesPorDeposito.getOrDefault(idDeposito, Set.of());
            List<AuditoriaJudicial> auditorias = auditoriasPorDeposito.getOrDefault(idDeposito, List.of());
            long totalVersiones = versionCounts.getOrDefault(idDeposito, 0L);

            Optional<Instant> fechaAprobacion = verificarPublicacionVersion(
                    deposito, version, totalVersiones, aprobadas, historialesSolicitud, auditorias);
            fechaAprobacion.ifPresent(fecha -> result.add(new PublicacionAcreditada(version, fecha)));
        }
        return result;
    }

    private void validarLimiteEvidencias(List<?> evidencias, Integer maxEvidenciasRelacionadas) {
        if (maxEvidenciasRelacionadas != null && evidencias.size() > maxEvidenciasRelacionadas) {
            throw new ReporteLimiteExcedidoException();
        }
    }

    private Optional<Instant> verificarPublicacionVersion(
            DepositoJudicial deposito,
            DepositoVersion version,
            long totalVersiones,
            List<SolicitudCambio> aprobadas,
            Set<Long> historialesSolicitud,
            List<AuditoriaJudicial> auditorias) {
        if (aprobadas.isEmpty()) {
            return Optional.empty();
        }

        // 0. Requisito obligatorio (TASK-77F, P0-1): el depósito debe haber nacido de exactamente una
        //    ALTA_DEPOSITO aprobada con cuatro ojos, vinculada al depósito por la solicitud, el historial
        //    y la auditoría DEPOSITO_REGISTRADO, y cuyo payload identifica el depósito (número, depositante,
        //    moneda, monto, beneficiario, expediente y fecha de emisión). Una MODIFICACION_DEPOSITO aprobada
        //    nunca sustituye ese alta: un depósito de alta directa histórica no se publica.
        List<SolicitudCambio> altasAcreditadas = aprobadas.stream()
                .filter(sc -> altaOficialAcreditada(sc, deposito, historialesSolicitud, auditorias))
                .toList();
        if (altasAcreditadas.size() != 1) {
            return Optional.empty();
        }
        SolicitudCambio altaOficial = altasAcreditadas.get(0);

        // 1. Verificar MODIFICACION_DEPOSITO aprobada explícitamente vinculada a version.idVersion
        //    mediante el registro inmutable DEPOSITO_VERSIONADO en auditoria_judicial + historial_deposito.
        for (SolicitudCambio sc : aprobadas) {
            if (sc.getTipoCambio() != TipoCambio.MODIFICACION_DEPOSITO || !cumpleCuatroOjos(sc)) {
                continue;
            }
            if (!historialesSolicitud.contains(sc.getIdSolicitudCambio())) {
                continue;
            }
            boolean auditVersionVinculada = auditorias.stream().anyMatch(aud ->
                    ACCION_DEPOSITO_VERSIONADO.equals(aud.getAccion())
                            && jsonContieneId(aud.getDetalle(), "idVersion", version.getIdVersion())
                            && jsonContieneId(aud.getDetalle(), "idSolicitudCambio", sc.getIdSolicitudCambio())
                            && idVersionBaseSolicitud(sc) != null
                            && jsonContieneId(aud.getDetalle(), "idVersionAnterior", idVersionBaseSolicitud(sc)));
            if (auditVersionVinculada && payloadModificacionCoincide(sc.getDatosPropuestos(), version)) {
                return Optional.ofNullable(sc.getFechaValidacion());
            }
        }

        // 2. La ALTA_DEPOSITO acreditada publica por sí sola únicamente la versión única/inicial que creó
        //    (nunca acredita versiones posteriores v2+); sus campos administrativos deben coincidir.
        if (totalVersiones == 1L
                && camposAdministrativosCoinciden(parseJsonSafely(altaOficial.getDatosPropuestos()), version, false)) {
            return Optional.ofNullable(altaOficial.getFechaValidacion());
        }

        return Optional.empty();
    }

    /**
     * Regla central de publicación (TASK-77F, P0-1): indica si la solicitud es la ALTA_DEPOSITO oficial
     * del depósito, es decir, aprobada con cuatro ojos, vinculada inequívocamente al depósito por la propia
     * solicitud ({@code solicitudesPorDeposito}), por el historial y por la auditoría
     * {@code DEPOSITO_REGISTRADO} (que referencia esta solicitud y este depósito), y con un payload que
     * identifica el depósito. No basta con el número del depósito ni con una modificación aprobada.
     */
    private boolean altaOficialAcreditada(
            SolicitudCambio sc,
            DepositoJudicial deposito,
            Set<Long> historialesSolicitud,
            List<AuditoriaJudicial> auditorias) {
        if (sc.getTipoCambio() != TipoCambio.ALTA_DEPOSITO || !cumpleCuatroOjos(sc)) {
            return false;
        }
        if (sc.getDeposito() == null || deposito.getIdDeposito() == null
                || !Objects.equals(sc.getDeposito().getIdDeposito(), deposito.getIdDeposito())) {
            return false;
        }
        if (!historialesSolicitud.contains(sc.getIdSolicitudCambio())) {
            return false;
        }
        boolean auditAltaVinculada = auditorias.stream().anyMatch(aud ->
                ACCION_DEPOSITO_REGISTRADO.equals(aud.getAccion())
                        && jsonContieneId(aud.getDetalle(), "idSolicitudCambio", sc.getIdSolicitudCambio())
                        && jsonContieneId(aud.getDetalle(), "idDeposito", deposito.getIdDeposito()));
        return auditAltaVinculada && payloadAltaIdentificaDeposito(sc.getDatosPropuestos(), deposito);
    }

    private boolean cumpleCuatroOjos(SolicitudCambio sc) {
        return sc.getEstadoSolicitud() == EstadoSolicitud.APROBADA
                && sc.getIdUsuarioValida() != null
                && sc.getIdUsuarioRegistra() != null
                && !sc.getIdUsuarioValida().equals(sc.getIdUsuarioRegistra());
    }

    private boolean esFinancieramenteConsistente(DepositoJudicial d, DepositoVersion v) {
        return d.getNumeroDeposito() != null && Objects.equals(d.getNumeroDeposito(), v.getNumeroDeposito())
                && d.getDepositante() != null && Objects.equals(d.getDepositante(), v.getDepositante())
                && d.getMoneda() != null && Objects.equals(d.getMoneda(), v.getMoneda())
                && d.getMonto() != null && v.getMonto() != null && d.getMonto().compareTo(v.getMonto()) == 0;
    }

    /**
     * El payload de la ALTA identifica el depósito: datos financieros inmutables de {@code deposito_judicial},
     * beneficiario, expediente y fecha de emisión. No compara campos administrativos, que una
     * MODIFICACION_DEPOSITO aprobada puede cambiar legítimamente en versiones posteriores.
     */
    private boolean payloadAltaIdentificaDeposito(String rawDatosPropuestos, DepositoJudicial deposito) {
        JsonNode root = parseJsonSafely(rawDatosPropuestos);
        if (root == null || !root.isObject()) {
            return false;
        }
        if (!tieneSoloCamposAlta(root)) return false;
        String monedaPayload = textOrNull(root, "moneda");
        String monedaNorm = (monedaPayload == null || monedaPayload.isBlank()) ? "PEN" : monedaPayload.trim();
        BigDecimal montoPayload = decimalOrNull(root, "monto");

        boolean financieroOk = Objects.equals(textOrNull(root, "numeroDeposito"), deposito.getNumeroDeposito())
                && Objects.equals(textOrNull(root, "depositante"), deposito.getDepositante())
                && Objects.equals(monedaNorm, deposito.getMoneda())
                && montoPayload != null && deposito.getMonto() != null
                && montoPayload.compareTo(deposito.getMonto()) == 0;

        boolean beneficioOk = deposito.getBeneficiario() != null
                && root.hasNonNull("idBeneficiario")
                && root.get("idBeneficiario").canConvertToLong()
                && Objects.equals(root.get("idBeneficiario").asLong(-1L), deposito.getBeneficiario().getIdBeneficiario());
        boolean expedienteOk = deposito.getExpediente() != null && root.hasNonNull("idExpediente")
                && root.get("idExpediente").canConvertToLong()
                && Objects.equals(root.get("idExpediente").asLong(-1L), deposito.getExpediente().getIdExpediente());
        boolean fechaOk = fechaAltaCoincide(root, deposito);

        return financieroOk
                && beneficioOk
                && expedienteOk
                && fechaOk;
    }

    private boolean payloadModificacionCoincide(String rawDatosPropuestos, DepositoVersion version) {
        JsonNode root = parseJsonSafely(rawDatosPropuestos);
        if (root == null || !root.isObject() || !tieneSoloCamposModificacion(root)) {
            return false;
        }
        return camposAdministrativosCoinciden(root, version, true);
    }

    private boolean tieneSoloCamposModificacion(JsonNode root) {
        var names = root.fieldNames();
        while (names.hasNext()) {
            if (!CAMPOS_MODIFICACION_PUBLICABLES.contains(names.next())) return false;
        }
        return root.hasNonNull("accion") && "MODIFICACION_DEPOSITO".equals(textOrNull(root, "accion"));
    }

    private boolean tieneSoloCamposAlta(JsonNode root) {
        Set<String> permitted = Set.of("accion", "idExpediente", "idBeneficiario", "numeroDeposito",
                "depositante", "moneda", "monto", "fechaEmision", "organoJurisdiccional", "secretario",
                "demandante", "demandado", "motivoDeposito", "proveidoArchivoUuid", "proveidoHashSha256");
        var names = root.fieldNames();
        while (names.hasNext()) {
            if (!permitted.contains(names.next())) return false;
        }
        return root.hasNonNull("accion") && "ALTA_DEPOSITO".equals(textOrNull(root, "accion"));
    }

    private boolean fechaAltaCoincide(JsonNode root, DepositoJudicial deposito) {
        if (deposito.getFechaEmision() == null || !root.hasNonNull("fechaEmision")
                || !root.get("fechaEmision").isTextual()) return false;
        try {
            return deposito.getFechaEmision().equals(Instant.parse(root.get("fechaEmision").asText()));
        } catch (RuntimeException invalidDate) {
            return false;
        }
    }

    private Long idVersionBaseSolicitud(SolicitudCambio solicitud) {
        JsonNode snapshot = parseJsonSafely(solicitud.getDatosAnteriores());
        if (snapshot == null || !snapshot.hasNonNull("idVersionVigente")) return null;
        JsonNode id = snapshot.get("idVersionVigente");
        return id.isIntegralNumber() && id.canConvertToLong() && id.longValue() > 0 ? id.longValue() : null;
    }

    private boolean camposAdministrativosCoinciden(JsonNode root, DepositoVersion version, boolean motivoOpcionalHeredado) {
        if (!Objects.equals(textOrNull(root, "organoJurisdiccional"), version.getOrganoJurisdiccional())
                || !Objects.equals(textOrNull(root, "secretario"), version.getSecretario())
                || !Objects.equals(textOrNull(root, "demandante"), version.getDemandante())
                || !Objects.equals(textOrNull(root, "demandado"), version.getDemandado())) {
            return false;
        }
        if (root.has("motivoDeposito")) {
            return Objects.equals(textOrNull(root, "motivoDeposito"), version.getMotivoDeposito());
        }
        return motivoOpcionalHeredado || version.getMotivoDeposito() == null;
    }

    private boolean jsonContieneId(String rawJson, String fieldName, Long expectedId) {
        if (expectedId == null) {
            return false;
        }
        JsonNode root = parseJsonSafely(rawJson);
        if (root == null || !root.hasNonNull(fieldName)) {
            return false;
        }
        JsonNode node = root.get(fieldName);
        if (node.isIntegralNumber() && node.canConvertToLong()) {
            return node.longValue() == expectedId;
        }
        if (node.isTextual()) {
            return String.valueOf(expectedId).equals(node.asText().trim());
        }
        return false;
    }

    private JsonNode parseJsonSafely(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(rawJson);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private String textOrNull(JsonNode root, String field) {
        if (!root.hasNonNull(field)) {
            return null;
        }
        return root.get(field).asText();
    }

    private BigDecimal decimalOrNull(JsonNode root, String field) {
        if (!root.hasNonNull(field)) {
            return null;
        }
        JsonNode node = root.get(field);
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isTextual()) {
            try {
                return new BigDecimal(node.asText().trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private Long parseLongSafely(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private Sort parseSort(
            String sortParam,
            Map<String, String> whitelist,
            String defaultKey,
            Sort.Direction defaultDirection,
            String tieBreakerProperty) {
        if (sortParam == null || sortParam.isBlank()) {
            return Sort.by(
                    new Sort.Order(defaultDirection, whitelist.get(defaultKey)),
                    new Sort.Order(Sort.Direction.DESC, tieBreakerProperty));
        }

        String[] parts = sortParam.split(",");
        if (parts.length > 2) {
            throw new InvalidQueryParameterException("El parámetro 'sort' tiene un formato inválido.");
        }

        String requestedField = parts[0].trim();
        String mappedProperty = whitelist.get(requestedField);
        if (mappedProperty == null) {
            throw new InvalidQueryParameterException("El campo de ordenamiento indicado no está permitido.");
        }

        Sort.Direction direction = defaultDirection;
        if (parts.length == 2) {
            String dir = parts[1].trim().toUpperCase(Locale.ROOT);
            if ("ASC".equals(dir)) {
                direction = Sort.Direction.ASC;
            } else if ("DESC".equals(dir)) {
                direction = Sort.Direction.DESC;
            } else {
                throw new InvalidQueryParameterException("La dirección de ordenamiento debe ser 'asc' o 'desc'.");
            }
        }

        return Sort.by(
                new Sort.Order(direction, mappedProperty),
                new Sort.Order(Sort.Direction.DESC, tieBreakerProperty));
    }

    private record PublicacionAcreditada(DepositoVersion version, Instant fechaUltimaAprobacion) {
    }
}
