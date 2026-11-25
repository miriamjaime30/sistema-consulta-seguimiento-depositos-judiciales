package pe.gob.pj.ayacucho.judicial.change_request.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.SolicitarRevocacionAsociacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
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
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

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
    private static final List<EstadoSolicitud> ESTADOS_SOLICITUD_ABIERTA =
        List.of(EstadoSolicitud.PENDIENTE, EstadoSolicitud.OBSERVADA);

    private final SolicitudCambioRepository solicitudRepository;
    private final DepositoJudicialRepository depositoRepository;
    private final ExpedienteRepository expedienteRepository;
    private final BeneficiarioExpedienteRepository asociacionRepository;
    private final AuditoriaJudicialService auditoria;
    private final OutboxService outboxService;
    private final ObjectMapper objectMapper;

    public SolicitudCambioService(SolicitudCambioRepository solicitudRepository,
                                  DepositoJudicialRepository depositoRepository,
                                  ExpedienteRepository expedienteRepository,
                                  AuditoriaJudicialService auditoria,
                                  OutboxService outboxService) {
        this(solicitudRepository, depositoRepository, expedienteRepository, null,
             auditoria, outboxService, new ObjectMapper());
    }

    @Autowired
    public SolicitudCambioService(SolicitudCambioRepository solicitudRepository,
                                  DepositoJudicialRepository depositoRepository,
                                  ExpedienteRepository expedienteRepository,
                                  BeneficiarioExpedienteRepository asociacionRepository,
                                  AuditoriaJudicialService auditoria,
                                  OutboxService outboxService,
                                  ObjectMapper objectMapper) {
        this.solicitudRepository = solicitudRepository;
        this.depositoRepository = depositoRepository;
        this.expedienteRepository = expedienteRepository;
        this.asociacionRepository = asociacionRepository;
        this.auditoria = auditoria;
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
        detalleAuditoria.put("tipo", TipoCambio.REVOCACION_ASOCIACION.name());
        detalleAuditoria.put("idRelacion", idRelacion);
        detalleAuditoria.put("motivo", motivo);
        auditoria.registrar(idUsuarioRegistra, "SOLICITUD_REGISTRADA", "solicitud_cambio",
            String.valueOf(guardada.getIdSolicitudCambio()), toJson(detalleAuditoria), direccionIp);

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
        validarCuatroOjos(solicitud.getIdUsuarioRegistra(), idUsuarioValida);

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
        detalleSolicitud.put("resultado", EstadoSolicitud.APROBADA.name());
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
        validarCuatroOjos(solicitud.getIdUsuarioRegistra(), idUsuarioValida);
        solicitud.resolver(EstadoSolicitud.OBSERVADA, idUsuarioValida, motivoLimpio);
        SolicitudCambio guardada = solicitudRepository.save(solicitud);

        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("motivo", motivoLimpio);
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
        validarCuatroOjos(solicitud.getIdUsuarioRegistra(), idUsuarioValida);
        solicitud.resolver(EstadoSolicitud.RECHAZADA, idUsuarioValida, motivoLimpio);
        SolicitudCambio guardada = solicitudRepository.save(solicitud);

        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("motivo", motivoLimpio);
        detalle.put("resultado", EstadoSolicitud.RECHAZADA.name());
        auditoria.registrar(idUsuarioValida, "SOLICITUD_RECHAZADA", "solicitud_cambio",
            String.valueOf(guardada.getIdSolicitudCambio()), toJson(detalle), direccionIp);

        return SolicitudCambioResponse.from(guardada);
    }

    /**
     * CU-06: Lista solicitudes pendientes de revisión filtradas por authorities del validador.
     */
    public List<SolicitudCambioResponse> listarPendientes(Set<String> actorAuthorities) {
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
        return solicitudRepository
            .findByEstadoSolicitudAndTipoCambioInOrderByFechaRegistroAsc(EstadoSolicitud.PENDIENTE, tiposPermitidos)
            .stream()
            .map(SolicitudCambioResponse::from)
            .collect(Collectors.toList());
    }

    /**
     * CU-06: Lista todas las solicitudes pendientes de revisión.
     */
    public List<SolicitudCambioResponse> listarPendientes() {
        return solicitudRepository.findByEstadoSolicitud(EstadoSolicitud.PENDIENTE)
            .stream()
            .map(SolicitudCambioResponse::from)
            .collect(Collectors.toList());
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
     * CU-07: Valida que el validador sea diferente al registrador (cuatro ojos).
     * Esta restricción también la protege el CHECK de PostgreSQL 'chk_solicitud_cuatro_ojos'.
     */
    private void validarCuatroOjos(UUID idRegistrador, UUID idValidador) {
        if (idRegistrador != null && idRegistrador.equals(idValidador)) {
            throw new AutoaprobacionException();
        }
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
