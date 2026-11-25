package pe.gob.pj.ayacucho.judicial.change_request.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import pe.gob.pj.ayacucho.judicial.audit.domain.AuditoriaJudicial;
import pe.gob.pj.ayacucho.judicial.audit.repository.AuditoriaJudicialRepository;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.SolicitarRevocacionAsociacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.SubsanarRevocacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudActuacionResponse;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.exception.*;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import pe.gob.pj.ayacucho.judicial.change_request.dto.PageResponse;

/**
 * CU-06: Gestión de solicitudes de cambio (depósitos y revocación de asociaciones).
 * CU-07: Separación de responsabilidades (principio cuatro ojos).
 *
 * Concurrencia: utiliza exclusivamente bloqueo pesimista (SELECT ... FOR UPDATE) con orden
 * estricto solicitud_cambio -> beneficiario_expediente para evitar deadlocks e inconsistencias.
 */
@Service
@Transactional(readOnly = true)
public class SolicitudCambioService {

    public static final String AUTHORITY_DEPOSITO_REGISTRAR = "DEPOSITO_REGISTRAR";
    public static final String AUTHORITY_DEPOSITO_VALIDAR = "DEPOSITO_VALIDAR";
    public static final String AUTHORITY_ASOCIACION_REVOCAR_SOLICITAR = "ASOCIACION_REVOCAR_SOLICITAR";
    public static final String AUTHORITY_ASOCIACION_REVOCAR_VALIDAR = "ASOCIACION_REVOCAR_VALIDAR";

    private static final int MAX_MOTIVO_LENGTH = 500;
    private static final Pattern SHA256_HEX_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");
    private static final List<EstadoSolicitud> ESTADOS_SOLICITUD_ABIERTA =
        List.of(EstadoSolicitud.PENDIENTE, EstadoSolicitud.OBSERVADA);

    private final SolicitudCambioRepository solicitudRepository;
    private final DepositoJudicialRepository depositoRepository;
    private final ExpedienteRepository expedienteRepository;
    private final BeneficiarioExpedienteRepository asociacionRepository;
    private final AuditoriaJudicialService auditoria;
    private final AuditoriaJudicialRepository auditoriaRepository;
    private final OutboxService outboxService;
    private final ObjectMapper objectMapper;

    public SolicitudCambioService(SolicitudCambioRepository solicitudRepository,
                                  DepositoJudicialRepository depositoRepository,
                                  ExpedienteRepository expedienteRepository,
                                  AuditoriaJudicialService auditoria,
                                  OutboxService outboxService) {
        this(solicitudRepository, depositoRepository, expedienteRepository, null,
             auditoria, null, outboxService, new ObjectMapper());
    }

    public SolicitudCambioService(SolicitudCambioRepository solicitudRepository,
                                  DepositoJudicialRepository depositoRepository,
                                  ExpedienteRepository expedienteRepository,
                                  BeneficiarioExpedienteRepository asociacionRepository,
                                  AuditoriaJudicialService auditoria,
                                  OutboxService outboxService,
                                  ObjectMapper objectMapper) {
        this(solicitudRepository, depositoRepository, expedienteRepository, asociacionRepository,
             auditoria, null, outboxService, objectMapper);
    }

    @Autowired
    public SolicitudCambioService(SolicitudCambioRepository solicitudRepository,
                                  DepositoJudicialRepository depositoRepository,
                                  ExpedienteRepository expedienteRepository,
                                  BeneficiarioExpedienteRepository asociacionRepository,
                                  AuditoriaJudicialService auditoria,
                                  @Autowired(required = false) AuditoriaJudicialRepository auditoriaRepository,
                                  OutboxService outboxService,
                                  ObjectMapper objectMapper) {
        this.solicitudRepository = solicitudRepository;
        this.depositoRepository = depositoRepository;
        this.expedienteRepository = expedienteRepository;
        this.asociacionRepository = asociacionRepository;
        this.auditoria = auditoria;
        this.auditoriaRepository = auditoriaRepository;
        this.outboxService = outboxService;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    /**
     * CU-06: Registra una nueva solicitud de cambio verificando además las authorities del actor.
     */
    @Transactional
    public SolicitudCambioResponse registrar(RegistrarSolicitudCambioRequest req,
                                             UUID idUsuarioRegistra,
                                             String direccionIp,
                                             Set<String> actorAuthorities) {
        validarPermisoRegistroPorTipo(req.tipoCambio(), actorAuthorities);
        return registrar(req, idUsuarioRegistra, direccionIp);
    }

    /**
     * CU-06: Registra una nueva solicitud de cambio con estado PENDIENTE.
     * El usuario registrador se extrae siempre del JWT (sub), nunca del request body.
     */
    @Transactional
    public SolicitudCambioResponse registrar(RegistrarSolicitudCambioRequest req,
                                             UUID idUsuarioRegistra, String direccionIp) {
        if (idUsuarioRegistra == null) {
            throw new IllegalArgumentException("El identificador del usuario solicitante es obligatorio");
        }
        if (req.tipoCambio() == TipoCambio.REVOCACION_ASOCIACION) {
            if (req.idRelacion() == null) {
                throw new IllegalArgumentException(
                    "El identificador de asociación (idRelacion) es obligatorio para REVOCACION_ASOCIACION");
            }
            String motivo = extraerMotivoDesdeDatosPropuestos(req.datosPropuestos());
            return registrarRevocacionAsociacionInterna(
                req.idRelacion(), motivo, req.documentoHashSha256(), idUsuarioRegistra, direccionIp);
        }

        if (req.idRelacion() != null) {
            throw new IllegalArgumentException(
                "El campo idRelacion solo aplica al tipo REVOCACION_ASOCIACION");
        }

        var deposito = req.idDeposito() != null
            ? depositoRepository.findById(req.idDeposito())
                .orElseThrow(() -> new DepositoNotFoundException(req.idDeposito()))
            : null;

        var expediente = req.idExpediente() != null
            ? expedienteRepository.findById(req.idExpediente())
                .orElseThrow(() -> new ExpedienteNotFoundException(req.idExpediente()))
            : null;

        SolicitudCambio solicitud = SolicitudCambio.builder()
            .deposito(deposito)
            .expediente(expediente)
            .idUsuarioRegistra(idUsuarioRegistra)
            .tipoCambio(req.tipoCambio())
            .datosAnteriores(req.datosAnteriores())
            .datosPropuestos(req.datosPropuestos())
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .documentoHashSha256(req.documentoHashSha256())
            .build();

        SolicitudCambio guardada = solicitudRepository.save(solicitud);

        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("tipo", req.tipoCambio().name());
        auditoria.registrar(idUsuarioRegistra, "SOLICITUD_REGISTRADA", "solicitud_cambio",
            String.valueOf(guardada.getIdSolicitudCambio()), toJson(detalle), direccionIp);

        return SolicitudCambioResponse.from(guardada);
    }

    /**
     * Crea una solicitud de revocación de asociación mediante el flujo cuatro ojos (estado inicial PENDIENTE).
     * Adquiere bloqueo pesimista sobre BeneficiarioExpediente y verifica inexistencia de solicitud abierta.
     */
    @Transactional
    public SolicitudCambioResponse solicitarRevocacionAsociacion(Long idRelacion,
                                                                 SolicitarRevocacionAsociacionRequest req,
                                                                 UUID idUsuarioRegistra,
                                                                 String direccionIp) {
        if (idUsuarioRegistra == null) {
            throw new IllegalArgumentException("El identificador del usuario solicitante es obligatorio");
        }
        String motivo = req != null ? req.motivo() : null;
        String hash = req != null ? req.documentoHashSha256() : null;
        return registrarRevocacionAsociacionInterna(idRelacion, motivo, hash, idUsuarioRegistra, direccionIp);
    }

    private SolicitudCambioResponse registrarRevocacionAsociacionInterna(Long idRelacion,
                                                                           String motivoRaw,
                                                                           String documentoHashSha256,
                                                                           UUID idUsuarioRegistra,
                                                                           String direccionIp) {
        if (asociacionRepository == null) {
            throw new IllegalStateException("BeneficiarioExpedienteRepository no configurado");
        }
        String motivo = validarMotivoObligatorio(motivoRaw, "El motivo de revocación es obligatorio");

        BeneficiarioExpediente asociacion = asociacionRepository.findByIdWithLock(idRelacion)
            .orElseThrow(() -> new AsociacionNotFoundException(idRelacion));

        if (asociacion.getEstadoAsociacion() != EstadoAsociacion.ACTIVO) {
            throw new AsociacionNoActivaException(
                "No se puede solicitar revocación porque la asociación id=" + idRelacion
                + " se encuentra en estado " + asociacion.getEstadoAsociacion());
        }

        if (solicitudRepository.existsByBeneficiarioExpediente_IdRelacionAndTipoCambioAndEstadoSolicitudIn(
                idRelacion, TipoCambio.REVOCACION_ASOCIACION, ESTADOS_SOLICITUD_ABIERTA)) {
            throw new SolicitudDuplicadaException(idRelacion);
        }

        Map<String, Object> snapshotAnterior = new LinkedHashMap<>();
        snapshotAnterior.put("idRelacion", asociacion.getIdRelacion());
        snapshotAnterior.put("idBeneficiario",
            asociacion.getBeneficiario() != null ? asociacion.getBeneficiario().getIdBeneficiario() : null);
        snapshotAnterior.put("idExpediente",
            asociacion.getExpediente() != null ? asociacion.getExpediente().getIdExpediente() : null);
        snapshotAnterior.put("estadoAsociacion", asociacion.getEstadoAsociacion().name());
        snapshotAnterior.put("autorizado", asociacion.isAutorizado());

        Map<String, Object> propuesta = new LinkedHashMap<>();
        propuesta.put("accion", TipoCambio.REVOCACION_ASOCIACION.name());
        propuesta.put("estadoAsociacion", EstadoAsociacion.REVOCADO.name());
        propuesta.put("autorizado", false);
        propuesta.put("motivo", motivo);

        SolicitudCambio solicitud = SolicitudCambio.builder()
            .beneficiarioExpediente(asociacion)
            .expediente(asociacion.getExpediente())
            .idUsuarioRegistra(idUsuarioRegistra)
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .datosAnteriores(toJson(snapshotAnterior))
            .datosPropuestos(toJson(propuesta))
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .documentoHashSha256(documentoHashSha256)
            .build();

        SolicitudCambio guardada = solicitudRepository.save(solicitud);

        Map<String, Object> detalleAuditoria = new LinkedHashMap<>();
        detalleAuditoria.put("idSolicitud", guardada.getIdSolicitudCambio());
        detalleAuditoria.put("tipo", TipoCambio.REVOCACION_ASOCIACION.name());
        detalleAuditoria.put("tipoActuacion", "REGISTRO");
        detalleAuditoria.put("estadoAnterior", null);
        detalleAuditoria.put("estadoNuevo", EstadoSolicitud.PENDIENTE.name());
        detalleAuditoria.put("rondaRevision", guardada.getRondaRevision() != null ? guardada.getRondaRevision() : 1);
        detalleAuditoria.put("idRelacion", idRelacion);
        detalleAuditoria.put("motivo", motivo);
        if (documentoHashSha256 != null && !documentoHashSha256.isBlank()) {
            detalleAuditoria.put("documentoHashSha256", documentoHashSha256);
        }
        auditoria.registrar(idUsuarioRegistra, "SOLICITUD_REGISTRADA", "solicitud_cambio",
            String.valueOf(guardada.getIdSolicitudCambio()), toJson(detalleAuditoria), direccionIp);

        return SolicitudCambioResponse.from(guardada);
    }

    /**
     * TASK-RBAC-07: Subsanación explícita y reenvío a PENDIENTE de una solicitud OBSERVADA
     * de tipo REVOCACION_ASOCIACION.
     * - Exclusivo para REVOCACION_ASOCIACION y authority ASOCIACION_REVOCAR_SOLICITAR.
     * - Únicamente el usuario que registró originalmente la solicitud puede subsanarla.
     * - Bloqueo pesimista ordenado solicitud_cambio -> beneficiario_expediente.
     * - Conserva datosPropuestos e historial previo; reintento con idéntico payload es idempotente.
     */
    @Transactional
    public SolicitudCambioResponse subsanarRevocacionAsociacion(Long idRelacion,
                                                                 Long idSolicitud,
                                                                 SubsanarRevocacionRequest req,
                                                                 UUID idUsuarioActual,
                                                                 String direccionIp,
                                                                 Set<String> actorAuthorities) {
        if (actorAuthorities == null || !actorAuthorities.contains(AUTHORITY_ASOCIACION_REVOCAR_SOLICITAR)) {
            throw new AccessDeniedException(
                "No tiene autoridad " + AUTHORITY_ASOCIACION_REVOCAR_SOLICITAR + " para subsanar revocaciones");
        }
        if (idUsuarioActual == null) {
            throw new IllegalArgumentException("El identificador del usuario solicitante es obligatorio");
        }
        if (req == null) {
            throw new IllegalArgumentException("Los datos de subsanación son obligatorios");
        }
        String respuestaLimpia = validarMotivoObligatorio(
            req.respuesta(), "La respuesta a la observación es obligatoria");
        String hashNormalizado = normalizarYValidarHashSubsanacion(
            req.presentaDocumento(), req.documentoHashSha256());

        SolicitudCambio solicitud = buscarSolicitudConLock(idSolicitud);

        if (solicitud.getTipoCambio() != TipoCambio.REVOCACION_ASOCIACION) {
            throw new EstadoInvalidoException(
                "Solo las solicitudes de revocación de asociación admiten subsanación explícita");
        }
        if (solicitud.getBeneficiarioExpediente() == null
                || !Objects.equals(solicitud.getBeneficiarioExpediente().getIdRelacion(), idRelacion)) {
            throw new IllegalArgumentException(
                "La solicitud id=" + idSolicitud + " no corresponde a la asociación id=" + idRelacion);
        }
        if (!idUsuarioActual.equals(solicitud.getIdUsuarioRegistra())) {
            throw new AccessDeniedException(
                "Únicamente el usuario que registró originalmente la solicitud puede subsanarla");
        }

        if (solicitud.getEstadoSolicitud().isTerminal()) {
            throw new EstadoInvalidoException(
                "No se puede subsanar una solicitud en estado terminal " + solicitud.getEstadoSolicitud());
        }

        // Reintento idempotente solo cuando ya pasó a PENDIENTE con exactamente la misma subsanación
        if (solicitud.getEstadoSolicitud() == EstadoSolicitud.PENDIENTE) {
            boolean hashCoincide = (solicitud.getDocumentoSubsanacionHashSha256() == null && hashNormalizado == null)
                || (solicitud.getDocumentoSubsanacionHashSha256() != null
                    && hashNormalizado != null
                    && solicitud.getDocumentoSubsanacionHashSha256().equalsIgnoreCase(hashNormalizado));

            if (solicitud.getFechaSubsanacion() != null
                    && idUsuarioActual.equals(solicitud.getIdUsuarioSubsana())
                    && Objects.equals(solicitud.getRespuestaSubsanacion(), respuestaLimpia)
                    && hashCoincide) {
                return SolicitudCambioResponse.from(solicitud);
            }
            throw new EstadoInvalidoException(
                "La solicitud id=" + idSolicitud + " se encuentra en estado PENDIENTE y no requiere subsanación");
        }

        if (solicitud.getEstadoSolicitud() != EstadoSolicitud.OBSERVADA) {
            throw new EstadoInvalidoException(
                "La solicitud id=" + idSolicitud + " debe estar en estado OBSERVADA para ser subsanada");
        }

        if (asociacionRepository == null) {
            throw new IllegalStateException("BeneficiarioExpedienteRepository no configurado");
        }
        // Orden estricto de bloqueo: SolicitudCambio (ya bloqueada) -> BeneficiarioExpediente
        BeneficiarioExpediente asociacion = asociacionRepository.findByIdWithLock(idRelacion)
            .orElseThrow(() -> new AsociacionNotFoundException(idRelacion));
        if (asociacion.getEstadoAsociacion() != EstadoAsociacion.ACTIVO) {
            throw new AsociacionNoActivaException(
                "No se puede subsanar la solicitud porque la asociación id=" + idRelacion
                + " ya no está activa; estado actual=" + asociacion.getEstadoAsociacion());
        }

        String estadoAnterior = solicitud.getEstadoSolicitud().name();
        Integer rondaAnterior = solicitud.getRondaRevision() != null ? solicitud.getRondaRevision() : 1;
        String motivoObservacionVigente = solicitud.getMotivoObservacion();
        UUID idUsuarioObserva = solicitud.getIdUsuarioObserva();

        solicitud.subsanarYReenviar(idUsuarioActual, respuestaLimpia, hashNormalizado);
        SolicitudCambio guardada = solicitudRepository.save(solicitud);

        Map<String, Object> detalleAuditoria = new LinkedHashMap<>();
        detalleAuditoria.put("idSolicitud", guardada.getIdSolicitudCambio());
        detalleAuditoria.put("tipo", guardada.getTipoCambio().name());
        detalleAuditoria.put("tipoActuacion", "SUBSANACION");
        detalleAuditoria.put("estadoAnterior", estadoAnterior);
        detalleAuditoria.put("estadoNuevo", EstadoSolicitud.PENDIENTE.name());
        detalleAuditoria.put("rondaRevision", rondaAnterior);
        detalleAuditoria.put("rondaSiguiente", guardada.getRondaRevision());
        detalleAuditoria.put("idRelacion", idRelacion);
        detalleAuditoria.put("motivoObservacion", motivoObservacionVigente);
        detalleAuditoria.put("respuestaSubsanacion", respuestaLimpia);
        if (hashNormalizado != null) {
            detalleAuditoria.put("documentoHashSha256", hashNormalizado);
        }
        if (idUsuarioObserva != null) {
            detalleAuditoria.put("idUsuarioObserva", idUsuarioObserva.toString());
        }
        detalleAuditoria.put("idUsuarioSolicita", idUsuarioActual.toString());

        auditoria.registrar(idUsuarioActual, "SOLICITUD_SUBSANADA", "solicitud_cambio",
            String.valueOf(guardada.getIdSolicitudCambio()), toJson(detalleAuditoria), direccionIp);

        // No se emite evento Outbox ni se altera la asociación: es transición interna hacia PENDIENTE.
        return SolicitudCambioResponse.from(guardada);
    }

    /**
     * CU-07: Aprueba una solicitud validando además permisos granulares por tipo de cambio.
     */
    @Transactional
    public SolicitudCambioResponse aprobar(Long idSolicitud, UUID idUsuarioValida,
                                           String direccionIp, Set<String> actorAuthorities) {
        SolicitudCambio solicitud = buscarSolicitudConLock(idSolicitud);
        validarPermisoValidacionPorTipo(solicitud.getTipoCambio(), actorAuthorities);
        return ejecutarAprobacionConLock(solicitud, idUsuarioValida, direccionIp);
    }

    /**
     * CU-07: Aprueba una solicitud (principio cuatro ojos).
     * El validador no puede ser el mismo que registró (AutoaprobacionException).
     * Para REVOCACION_ASOCIACION ejecuta atómicamente la revocación de BeneficiarioExpediente.
     */
    @Transactional
    public SolicitudCambioResponse aprobar(Long idSolicitud, UUID idUsuarioValida,
                                           String direccionIp) {
        SolicitudCambio solicitud = buscarSolicitudConLock(idSolicitud);
        return ejecutarAprobacionConLock(solicitud, idUsuarioValida, direccionIp);
    }

    private SolicitudCambioResponse ejecutarAprobacionConLock(SolicitudCambio solicitud,
                                                              UUID idUsuarioValida,
                                                              String direccionIp) {
        validarCuatroOjos(solicitud, idUsuarioValida);

        // Distinguir reintento idempotente del mismo validador vs repetición terminal inválida
        if (solicitud.getEstadoSolicitud() == EstadoSolicitud.APROBADA) {
            if (idUsuarioValida != null && idUsuarioValida.equals(solicitud.getIdUsuarioValida())) {
                return SolicitudCambioResponse.from(solicitud);
            }
            throw new EstadoInvalidoException(
                "La solicitud id=" + solicitud.getIdSolicitudCambio() + " ya fue aprobada por otro validador");
        }

        if (solicitud.getEstadoSolicitud().isTerminal()) {
            throw new IllegalStateException(
                "No se puede aprobar una solicitud en estado terminal " + solicitud.getEstadoSolicitud());
        }

        // Separación de validadores: quien observó la solicitud no puede aprobarla tras su subsanación
        if (solicitud.fueObservadaPor(idUsuarioValida)) {
            throw new AutoaprobacionException(
                "El validador que observó previamente la solicitud no puede aprobarla tras su subsanación (separación de validadores)");
        }

        BeneficiarioExpediente asociacionBloqueada = null;
        String motivoRevocacion = null;

        if (solicitud.getTipoCambio() == TipoCambio.REVOCACION_ASOCIACION) {
            if (asociacionRepository == null || solicitud.getBeneficiarioExpediente() == null
                    || solicitud.getBeneficiarioExpediente().getIdRelacion() == null) {
                throw new IllegalStateException(
                    "La solicitud de revocación no referencia una asociación válida");
            }
            Long idRelacion = solicitud.getBeneficiarioExpediente().getIdRelacion();
            // Orden estricto de bloqueo: SolicitudCambio (ya bloqueada) -> BeneficiarioExpediente
            asociacionBloqueada = asociacionRepository.findByIdWithLock(idRelacion)
                .orElseThrow(() -> new AsociacionNotFoundException(idRelacion));

            if (asociacionBloqueada.getEstadoAsociacion() != EstadoAsociacion.ACTIVO) {
                throw new AsociacionNoActivaException(
                    "La asociación id=" + idRelacion + " ya no está activa; estado actual="
                    + asociacionBloqueada.getEstadoAsociacion());
            }
            motivoRevocacion = extraerMotivoDesdeDatosPropuestos(solicitud.getDatosPropuestos());
        }

        String estadoAnterior = solicitud.getEstadoSolicitud().name();
        Integer rondaActual = solicitud.getRondaRevision() != null ? solicitud.getRondaRevision() : 1;
        solicitud.resolver(EstadoSolicitud.APROBADA, idUsuarioValida, null);
        SolicitudCambio guardada = solicitudRepository.save(solicitud);

        if (asociacionBloqueada != null) {
            asociacionBloqueada.revocar(
                motivoRevocacion,
                Instant.now(),
                idUsuarioValida,
                guardada.getIdSolicitudCambio());
            asociacionRepository.save(asociacionBloqueada);

            Map<String, Object> detalleAsociacion = new LinkedHashMap<>();
            detalleAsociacion.put("idSolicitudCambio", guardada.getIdSolicitudCambio());
            detalleAsociacion.put("idUsuarioSolicita",
                solicitud.getIdUsuarioRegistra() != null ? solicitud.getIdUsuarioRegistra().toString() : null);
            detalleAsociacion.put("idUsuarioRevoca", idUsuarioValida != null ? idUsuarioValida.toString() : null);
            detalleAsociacion.put("motivo", motivoRevocacion);
            detalleAsociacion.put("resultado", EstadoAsociacion.REVOCADO.name());

            auditoria.registrar(
                idUsuarioValida,
                "ASOCIACION_REVOCADA",
                "beneficiario_expediente",
                String.valueOf(asociacionBloqueada.getIdRelacion()),
                toJson(detalleAsociacion),
                direccionIp);
        }

        Map<String, Object> detalleSolicitud = new LinkedHashMap<>();
        detalleSolicitud.put("idSolicitud", guardada.getIdSolicitudCambio());
        detalleSolicitud.put("tipo", guardada.getTipoCambio().name());
        detalleSolicitud.put("tipoActuacion", "APROBACION");
        detalleSolicitud.put("estadoAnterior", estadoAnterior);
        detalleSolicitud.put("estadoNuevo", EstadoSolicitud.APROBADA.name());
        detalleSolicitud.put("rondaRevision", rondaActual);
        detalleSolicitud.put("resultado", EstadoSolicitud.APROBADA.name());
        if (guardada.getIdUsuarioRegistra() != null) {
            detalleSolicitud.put("idUsuarioSolicita", guardada.getIdUsuarioRegistra().toString());
        }
        if (guardada.getIdUsuarioObserva() != null) {
            detalleSolicitud.put("idUsuarioObserva", guardada.getIdUsuarioObserva().toString());
        }
        if (idUsuarioValida != null) {
            detalleSolicitud.put("idUsuarioValida", idUsuarioValida.toString());
        }
        if (guardada.getMotivoObservacion() != null) {
            detalleSolicitud.put("motivoObservacion", guardada.getMotivoObservacion());
        }
        if (guardada.getRespuestaSubsanacion() != null) {
            detalleSolicitud.put("respuestaSubsanacion", guardada.getRespuestaSubsanacion());
        }
        if (asociacionBloqueada != null) {
            detalleSolicitud.put("idRelacion", asociacionBloqueada.getIdRelacion());
        }

        auditoria.registrar(idUsuarioValida, "SOLICITUD_APROBADA", "solicitud_cambio",
            String.valueOf(guardada.getIdSolicitudCambio()), toJson(detalleSolicitud), direccionIp);

        outboxService.registrarEvento("SOLICITUD_APROBADA", "solicitud_cambio",
            String.valueOf(guardada.getIdSolicitudCambio()), toJson(detalleSolicitud));

        return SolicitudCambioResponse.from(guardada);
    }

    /**
     * CU-06: Observa la solicitud validando además permisos granulares por tipo de cambio.
     */
    @Transactional
    public SolicitudCambioResponse observar(Long idSolicitud, String motivo,
                                            UUID idUsuarioValida, String direccionIp,
                                            Set<String> actorAuthorities) {
        String motivoLimpio = validarMotivoObligatorio(motivo, "El motivo de observación es obligatorio");
        SolicitudCambio solicitud = buscarSolicitudConLock(idSolicitud);
        validarPermisoValidacionPorTipo(solicitud.getTipoCambio(), actorAuthorities);
        return ejecutarObservacionConLock(solicitud, motivoLimpio, idUsuarioValida, direccionIp);
    }

    /**
     * CU-06: Observa la solicitud con motivo obligatorio (vuelve a OBSERVADA para corrección).
     */
    @Transactional
    public SolicitudCambioResponse observar(Long idSolicitud, String motivo,
                                            UUID idUsuarioValida, String direccionIp) {
        String motivoLimpio = validarMotivoObligatorio(motivo, "El motivo de observación es obligatorio");
        SolicitudCambio solicitud = buscarSolicitudConLock(idSolicitud);
        return ejecutarObservacionConLock(solicitud, motivoLimpio, idUsuarioValida, direccionIp);
    }

    private SolicitudCambioResponse ejecutarObservacionConLock(SolicitudCambio solicitud,
                                                               String motivoLimpio,
                                                               UUID idUsuarioValida,
                                                               String direccionIp) {
        validarCuatroOjos(solicitud, idUsuarioValida);
        String estadoAnterior = solicitud.getEstadoSolicitud() != null ? solicitud.getEstadoSolicitud().name() : null;
        Integer rondaActual = solicitud.getRondaRevision() != null ? solicitud.getRondaRevision() : 1;

        solicitud.resolver(EstadoSolicitud.OBSERVADA, idUsuarioValida, motivoLimpio);
        SolicitudCambio guardada = solicitudRepository.save(solicitud);

        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("idSolicitud", guardada.getIdSolicitudCambio());
        detalle.put("tipo", guardada.getTipoCambio() != null ? guardada.getTipoCambio().name() : null);
        detalle.put("tipoActuacion", "OBSERVACION");
        detalle.put("estadoAnterior", estadoAnterior);
        detalle.put("estadoNuevo", EstadoSolicitud.OBSERVADA.name());
        detalle.put("rondaRevision", rondaActual);
        detalle.put("motivoObservacion", motivoLimpio);
        if (idUsuarioValida != null) {
            detalle.put("idUsuarioObserva", idUsuarioValida.toString());
        }
        detalle.put("resultado", EstadoSolicitud.OBSERVADA.name());
        auditoria.registrar(idUsuarioValida, "SOLICITUD_OBSERVADA", "solicitud_cambio",
            String.valueOf(guardada.getIdSolicitudCambio()), toJson(detalle), direccionIp);

        return SolicitudCambioResponse.from(guardada);
    }

    /**
     * CU-06: Rechaza la solicitud validando además permisos granulares por tipo de cambio.
     */
    @Transactional
    public SolicitudCambioResponse rechazar(Long idSolicitud, String motivo,
                                            UUID idUsuarioValida, String direccionIp,
                                            Set<String> actorAuthorities) {
        String motivoLimpio = validarMotivoObligatorio(motivo, "El motivo de rechazo es obligatorio");
        SolicitudCambio solicitud = buscarSolicitudConLock(idSolicitud);
        validarPermisoValidacionPorTipo(solicitud.getTipoCambio(), actorAuthorities);
        return ejecutarRechazoConLock(solicitud, motivoLimpio, idUsuarioValida, direccionIp);
    }

    /**
     * CU-06: Rechaza la solicitud con motivo obligatorio (estado terminal RECHAZADA).
     */
    @Transactional
    public SolicitudCambioResponse rechazar(Long idSolicitud, String motivo,
                                            UUID idUsuarioValida, String direccionIp) {
        String motivoLimpio = validarMotivoObligatorio(motivo, "El motivo de rechazo es obligatorio");
        SolicitudCambio solicitud = buscarSolicitudConLock(idSolicitud);
        return ejecutarRechazoConLock(solicitud, motivoLimpio, idUsuarioValida, direccionIp);
    }

    private SolicitudCambioResponse ejecutarRechazoConLock(SolicitudCambio solicitud,
                                                           String motivoLimpio,
                                                           UUID idUsuarioValida,
                                                           String direccionIp) {
        validarCuatroOjos(solicitud, idUsuarioValida);
        String estadoAnterior = solicitud.getEstadoSolicitud() != null ? solicitud.getEstadoSolicitud().name() : null;
        Integer rondaActual = solicitud.getRondaRevision() != null ? solicitud.getRondaRevision() : 1;
        String motivoObservacionPrevio = solicitud.getMotivoObservacion();

        solicitud.resolver(EstadoSolicitud.RECHAZADA, idUsuarioValida, motivoLimpio);
        SolicitudCambio guardada = solicitudRepository.save(solicitud);

        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("idSolicitud", guardada.getIdSolicitudCambio());
        detalle.put("tipo", guardada.getTipoCambio() != null ? guardada.getTipoCambio().name() : null);
        detalle.put("tipoActuacion", "RECHAZO");
        detalle.put("estadoAnterior", estadoAnterior);
        detalle.put("estadoNuevo", EstadoSolicitud.RECHAZADA.name());
        detalle.put("rondaRevision", rondaActual);
        detalle.put("motivo", motivoLimpio);
        detalle.put("motivoResolucion", motivoLimpio);
        if (motivoObservacionPrevio != null) {
            detalle.put("motivoObservacion", motivoObservacionPrevio);
        }
        if (idUsuarioValida != null) {
            detalle.put("idUsuarioValida", idUsuarioValida.toString());
        }
        detalle.put("resultado", EstadoSolicitud.RECHAZADA.name());
        auditoria.registrar(idUsuarioValida, "SOLICITUD_RECHAZADA", "solicitud_cambio",
            String.valueOf(guardada.getIdSolicitudCambio()), toJson(detalle), direccionIp);

        return SolicitudCambioResponse.from(guardada);
    }

    /**
     * CU-06: Lista solicitudes pendientes de revisión con paginación FIFO segura.
     *
     * <p>Aplica RBAC en SQL antes de paginar: solo se incluyen los {@code TipoCambio}
     * autorizados por las authorities del actor. Si se indica un {@code tipoCambioFiltro},
     * se verifica que el actor tenga permiso sobre ese tipo antes de restringir la consulta.
     *
     * @param actorAuthorities authorities del usuario autenticado.
     * @param page             índice 0-based de la página solicitada.
     * @param size             tamaño de página (1-100).
     * @param tipoCambioFiltro filtro opcional por tipo de cambio; {@code null} devuelve todos los autorizados.
     * @return página de solicitudes en estado {@code PENDIENTE} visible para el actor.
     * @throws AccessDeniedException si el actor no tiene authorities de validación o solicita
     *                               un tipo de cambio que no le corresponde.
     */
    public PageResponse<SolicitudCambioResponse> listarPendientes(
            Set<String> actorAuthorities,
            int page,
            int size,
            TipoCambio tipoCambioFiltro) {
        Collection<TipoCambio> tiposPermitidos = EnumSet.noneOf(TipoCambio.class);
        if (actorAuthorities != null && actorAuthorities.contains(AUTHORITY_DEPOSITO_VALIDAR)) {
            tiposPermitidos.add(TipoCambio.ALTA_DEPOSITO);
            tiposPermitidos.add(TipoCambio.MODIFICACION_DEPOSITO);
            tiposPermitidos.add(TipoCambio.ANULACION_DEPOSITO);
        }
        if (actorAuthorities != null && actorAuthorities.contains(AUTHORITY_ASOCIACION_REVOCAR_VALIDAR)) {
            tiposPermitidos.add(TipoCambio.REVOCACION_ASOCIACION);
        }
        if (tiposPermitidos.isEmpty()) {
            throw new AccessDeniedException("No tiene permiso para listar solicitudes pendientes");
        }
        if (tipoCambioFiltro != null) {
            if (!tiposPermitidos.contains(tipoCambioFiltro)) {
                throw new AccessDeniedException(
                    "No tiene permiso para filtrar por tipoCambio=" + tipoCambioFiltro.name());
            }
            tiposPermitidos = EnumSet.of(tipoCambioFiltro);
        }
        var pageable = PageRequest.of(page, size,
            Sort.by(Sort.Order.asc("fechaRegistro"), Sort.Order.asc("idSolicitudCambio")));
        var resultado = solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(
            EstadoSolicitud.PENDIENTE, tiposPermitidos, pageable);
        return PageResponse.from(resultado.map(SolicitudCambioResponse::from));
    }

    /**
     * CU-06: Historial de solicitudes de un depósito.
     */
    public List<SolicitudCambioResponse> historialPorDeposito(Long idDeposito) {
        return solicitudRepository.findByDeposito_IdDepositoOrderByFechaRegistroDesc(idDeposito)
            .stream()
            .map(SolicitudCambioResponse::from)
            .collect(Collectors.toList());
    }

    /**
     * Historial de solicitudes de revocación vinculadas a una asociación.
     */
    public List<SolicitudCambioResponse> historialPorAsociacion(Long idRelacion) {
        if (asociacionRepository != null && !asociacionRepository.existsById(idRelacion)) {
            throw new AsociacionNotFoundException(idRelacion);
        }
        return solicitudRepository.findByBeneficiarioExpediente_IdRelacionOrderByFechaRegistroDesc(idRelacion)
            .stream()
            .map(SolicitudCambioResponse::from)
            .collect(Collectors.toList());
    }

    public SolicitudCambioResponse buscarPorId(Long idSolicitud) {
        return SolicitudCambioResponse.from(buscarSolicitud(idSolicitud));
    }

    public SolicitudCambioResponse buscarPorId(Long idSolicitud, Set<String> actorAuthorities) {
        SolicitudCambio solicitud = buscarSolicitud(idSolicitud);
        validarPermisoLecturaPorTipo(solicitud.getTipoCambio(), actorAuthorities);
        return SolicitudCambioResponse.from(solicitud);
    }

    /**
     * TASK-RBAC-07: Consulta el historial cronológico inmutable de actuaciones registrado
     * en auditoria_judicial para la solicitud indicada (sin exponer IP ni datos sensibles).
     */
    public List<SolicitudActuacionResponse> historialActuaciones(Long idSolicitud, Set<String> actorAuthorities) {
        SolicitudCambio solicitud = buscarSolicitud(idSolicitud);
        validarPermisoLecturaPorTipo(solicitud.getTipoCambio(), actorAuthorities);
        if (auditoriaRepository == null) {
            return List.of();
        }
        return auditoriaRepository
            .findByEntidadAndIdEntidadOrderByFechaOperacionAscIdAuditoriaAsc(
                "solicitud_cambio", String.valueOf(idSolicitud))
            .stream()
            .map(a -> mapAuditoriaToActuacion(idSolicitud, a))
            .collect(Collectors.toList());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private SolicitudCambio buscarSolicitud(Long idSolicitud) {
        return solicitudRepository.findById(idSolicitud)
            .orElseThrow(() -> new SolicitudNotFoundException(idSolicitud));
    }

    private SolicitudCambio buscarSolicitudConLock(Long idSolicitud) {
        return solicitudRepository.findByIdWithLock(idSolicitud)
            .orElseThrow(() -> new SolicitudNotFoundException(idSolicitud));
    }

    /**
     * CU-07: Valida que el validador sea diferente al registrador y al subsanador (cuatro ojos).
     * Esta restricción también la protege el CHECK de PostgreSQL 'chk_solicitud_cuatro_ojos'.
     */
    private void validarCuatroOjos(SolicitudCambio solicitud, UUID idValidador) {
        if (solicitud.getIdUsuarioRegistra() != null && solicitud.getIdUsuarioRegistra().equals(idValidador)) {
            throw new AutoaprobacionException();
        }
        if (solicitud.getIdUsuarioSubsana() != null && solicitud.getIdUsuarioSubsana().equals(idValidador)) {
            throw new AutoaprobacionException(
                "El usuario que subsanó la solicitud no puede validarla (principio cuatro ojos)");
        }
    }

    private String normalizarYValidarHashSubsanacion(Boolean presentaDocumento, String rawHash) {
        String limpio = rawHash != null && !rawHash.isBlank() ? rawHash.trim() : null;
        if (Boolean.TRUE.equals(presentaDocumento) && limpio == null) {
            throw new IllegalArgumentException(
                "El hash SHA-256 es obligatorio cuando se presenta un documento de sustento");
        }
        if (limpio != null && !SHA256_HEX_PATTERN.matcher(limpio).matches()) {
            throw new IllegalArgumentException(
                "El hash SHA-256 del documento sustento debe tener exactamente 64 caracteres hexadecimales");
        }
        return limpio != null ? limpio.toLowerCase(Locale.ROOT) : null;
    }

    private SolicitudActuacionResponse mapAuditoriaToActuacion(Long idSolicitud, AuditoriaJudicial aud) {
        JsonNode node = null;
        if (aud.getDetalle() != null && !aud.getDetalle().isBlank()) {
            try {
                node = objectMapper.readTree(aud.getDetalle());
            } catch (JsonProcessingException ignored) {
                node = null;
            }
        }
        String tipoActuacion = textField(node, "tipoActuacion");
        if (tipoActuacion == null) {
            tipoActuacion = inferirTipoActuacion(aud.getAccion());
        }
        String estadoAnterior = textField(node, "estadoAnterior");
        String estadoNuevo = textField(node, "estadoNuevo");
        if (estadoNuevo == null) {
            estadoNuevo = textField(node, "resultado");
        }
        Integer ronda = node != null && node.hasNonNull("rondaRevision") && node.get("rondaRevision").canConvertToInt()
            ? node.get("rondaRevision").asInt()
            : null;
        String motivoObservacion = textField(node, "motivoObservacion");
        if (motivoObservacion == null && "SOLICITUD_OBSERVADA".equals(aud.getAccion())) {
            motivoObservacion = textField(node, "motivo");
        }
        String respuestaSubsanacion = textField(node, "respuestaSubsanacion");
        String motivoResolucion = textField(node, "motivoResolucion");
        if (motivoResolucion == null && "SOLICITUD_RECHAZADA".equals(aud.getAccion())) {
            motivoResolucion = textField(node, "motivo");
        }
        String hash = textField(node, "documentoHashSha256");

        return new SolicitudActuacionResponse(
            aud.getIdAuditoria(),
            idSolicitud,
            aud.getIdUsuario(),
            aud.getAccion(),
            tipoActuacion,
            estadoAnterior,
            estadoNuevo,
            ronda,
            motivoObservacion,
            respuestaSubsanacion,
            motivoResolucion,
            hash,
            aud.getFechaOperacion()
        );
    }

    private static String textField(JsonNode node, String field) {
        return node != null && node.hasNonNull(field) ? node.get(field).asText() : null;
    }

    private static String inferirTipoActuacion(String accion) {
        if (accion == null) {
            return null;
        }
        return switch (accion) {
            case "SOLICITUD_REGISTRADA" -> "REGISTRO";
            case "SOLICITUD_OBSERVADA" -> "OBSERVACION";
            case "SOLICITUD_SUBSANADA" -> "SUBSANACION";
            case "SOLICITUD_APROBADA" -> "APROBACION";
            case "SOLICITUD_RECHAZADA" -> "RECHAZO";
            default -> accion;
        };
    }

    private void validarPermisoRegistroPorTipo(TipoCambio tipoCambio, Set<String> authorities) {
        String requerida = tipoCambio == TipoCambio.REVOCACION_ASOCIACION
            ? AUTHORITY_ASOCIACION_REVOCAR_SOLICITAR
            : AUTHORITY_DEPOSITO_REGISTRAR;
        if (authorities == null || !authorities.contains(requerida)) {
            throw new AccessDeniedException("No tiene autoridad " + requerida + " para registrar " + tipoCambio);
        }
    }

    private void validarPermisoValidacionPorTipo(TipoCambio tipoCambio, Set<String> authorities) {
        String requerida = tipoCambio == TipoCambio.REVOCACION_ASOCIACION
            ? AUTHORITY_ASOCIACION_REVOCAR_VALIDAR
            : AUTHORITY_DEPOSITO_VALIDAR;
        if (authorities == null || !authorities.contains(requerida)) {
            throw new AccessDeniedException("No tiene autoridad " + requerida + " para validar " + tipoCambio);
        }
    }

    private void validarPermisoLecturaPorTipo(TipoCambio tipoCambio, Set<String> authorities) {
        if (authorities == null) {
            throw new AccessDeniedException("Sin autoridades para consultar solicitud");
        }
        boolean autorizado = tipoCambio == TipoCambio.REVOCACION_ASOCIACION
            ? authorities.contains(AUTHORITY_ASOCIACION_REVOCAR_SOLICITAR)
                || authorities.contains(AUTHORITY_ASOCIACION_REVOCAR_VALIDAR)
                || authorities.contains("ASOCIACION_CONSULTAR")
            : authorities.contains(AUTHORITY_DEPOSITO_REGISTRAR)
                || authorities.contains(AUTHORITY_DEPOSITO_VALIDAR);
        if (!autorizado) {
            throw new AccessDeniedException("No tiene autoridad para consultar solicitudes de " + tipoCambio);
        }
    }

    private String validarMotivoObligatorio(String motivo, String mensajeVacio) {
        if (motivo == null || motivo.isBlank()) {
            throw new IllegalArgumentException(mensajeVacio);
        }
        String limpio = motivo.trim();
        if (limpio.length() > MAX_MOTIVO_LENGTH) {
            throw new IllegalArgumentException(
                "El motivo no puede exceder los " + MAX_MOTIVO_LENGTH + " caracteres");
        }
        return limpio;
    }

    private String extraerMotivoDesdeDatosPropuestos(String datosPropuestos) {
        if (datosPropuestos == null || datosPropuestos.isBlank()) {
            throw new IllegalArgumentException("El motivo de revocación es obligatorio");
        }
        String trimmed = datosPropuestos.trim();
        if (trimmed.startsWith("{")) {
            try {
                JsonNode node = objectMapper.readTree(trimmed);
                if (node.hasNonNull("motivo")) {
                    return validarMotivoObligatorio(node.get("motivo").asText(),
                        "El motivo de revocación es obligatorio");
                }
            } catch (JsonProcessingException ex) {
                throw new IllegalArgumentException("Formato JSON inválido en datosPropuestos", ex);
            }
        }
        return validarMotivoObligatorio(trimmed, "El motivo de revocación es obligatorio");
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("No se pudo serializar JSON de solicitud o auditoría", ex);
        }
    }
}
