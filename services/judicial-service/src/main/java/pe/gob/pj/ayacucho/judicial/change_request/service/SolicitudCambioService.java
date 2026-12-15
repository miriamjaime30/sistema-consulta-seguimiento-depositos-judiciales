package pe.gob.pj.ayacucho.judicial.change_request.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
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
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudActuacionResponse;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.domain.HistorialDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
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
 * CU-06: Gestión de solicitudes de cambio (depósitos y revocación de
 * asociaciones).
 * CU-07: Separación de responsabilidades (principio cuatro ojos).
 *
 * Concurrencia: utiliza exclusivamente bloqueo pesimista (SELECT ... FOR
 * UPDATE) con orden
 * estricto solicitud_cambio -> beneficiario_expediente para evitar deadlocks e
 * inconsistencias.
 */
@Service
@Transactional(readOnly = true)
public class SolicitudCambioService {

    public static final String AUTHORITY_DEPOSITO_REGISTRAR = "DEPOSITO_REGISTRAR";
    public static final String AUTHORITY_DEPOSITO_VALIDAR = "DEPOSITO_VALIDAR";
    public static final String AUTHORITY_ASOCIACION_REVOCAR_SOLICITAR = "ASOCIACION_REVOCAR_SOLICITAR";
    public static final String AUTHORITY_ASOCIACION_REVOCAR_VALIDAR = "ASOCIACION_REVOCAR_VALIDAR";

    private static final int MAX_MOTIVO_LENGTH = 500;
    /** TASK-UX-03 (E): espacio de nombres del bloqueo transaccional por número de depósito. */
    static final String CLAVE_BLOQUEO_NUMERO_DEPOSITO = "scs:deposito:numero:";
    private static final Pattern SHA256_HEX_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");
    private static final List<EstadoSolicitud> ESTADOS_SOLICITUD_ABIERTA = List.of(EstadoSolicitud.PENDIENTE,
            EstadoSolicitud.OBSERVADA);
    private static final Collection<TipoCambio> TIPOS_DEPOSITO_MUTABLES = EnumSet.of(TipoCambio.MODIFICACION_DEPOSITO,
            TipoCambio.ANULACION_DEPOSITO);

    private final SolicitudCambioRepository solicitudRepository;
    private final DepositoJudicialRepository depositoRepository;
    private final DepositoVersionRepository versionRepository;
    private final HistorialDepositoRepository historialRepository;
    private final ExpedienteRepository expedienteRepository;
    private final BeneficiarioRepository beneficiarioRepository;
    private final BeneficiarioExpedienteRepository asociacionRepository;
    private final AuditoriaJudicialService auditoria;
    private final AuditoriaJudicialRepository auditoriaRepository;
    private final OutboxService outboxService;
    private final ObjectMapper objectMapper;
    private final DepositoSolicitudPayloadValidator depositoPayloadValidator;

    public SolicitudCambioService(SolicitudCambioRepository solicitudRepository,
            DepositoJudicialRepository depositoRepository,
            ExpedienteRepository expedienteRepository,
            AuditoriaJudicialService auditoria,
            OutboxService outboxService) {
        this(solicitudRepository, depositoRepository, null, null, expedienteRepository, null, null,
                auditoria, null, outboxService, new ObjectMapper());
    }

    public SolicitudCambioService(SolicitudCambioRepository solicitudRepository,
            DepositoJudicialRepository depositoRepository,
            ExpedienteRepository expedienteRepository,
            BeneficiarioExpedienteRepository asociacionRepository,
            AuditoriaJudicialService auditoria,
            OutboxService outboxService,
            ObjectMapper objectMapper) {
        this(solicitudRepository, depositoRepository, null, null, expedienteRepository, null, asociacionRepository,
                auditoria, null, outboxService, objectMapper);
    }

    public SolicitudCambioService(SolicitudCambioRepository solicitudRepository,
            DepositoJudicialRepository depositoRepository,
            ExpedienteRepository expedienteRepository,
            BeneficiarioExpedienteRepository asociacionRepository,
            AuditoriaJudicialService auditoria,
            AuditoriaJudicialRepository auditoriaRepository,
            OutboxService outboxService,
            ObjectMapper objectMapper) {
        this(solicitudRepository, depositoRepository, null, null, expedienteRepository, null, asociacionRepository,
                auditoria, auditoriaRepository, outboxService, objectMapper);
    }

    public SolicitudCambioService(SolicitudCambioRepository solicitudRepository,
            DepositoJudicialRepository depositoRepository,
            DepositoVersionRepository versionRepository,
            ExpedienteRepository expedienteRepository,
            BeneficiarioRepository beneficiarioRepository,
            BeneficiarioExpedienteRepository asociacionRepository,
            AuditoriaJudicialService auditoria,
            AuditoriaJudicialRepository auditoriaRepository,
            OutboxService outboxService,
            ObjectMapper objectMapper) {
        this(solicitudRepository, depositoRepository, versionRepository, null, expedienteRepository,
                beneficiarioRepository, asociacionRepository, auditoria, auditoriaRepository, outboxService,
                objectMapper);
    }

    /**
     * Constructor principal gestionado por Spring con inyección obligatoria
     * (fail-fast) de
     * todos los repositorios requeridos para registro, validación y aprobación
     * transaccional.
     * Únicamente {@code auditoriaRepository} conserva inyección opcional al usarse
     * solo en
     * la consulta de historial de actuaciones con degradación controlada.
     */
    @Autowired
    public SolicitudCambioService(SolicitudCambioRepository solicitudRepository,
            DepositoJudicialRepository depositoRepository,
            DepositoVersionRepository versionRepository,
            HistorialDepositoRepository historialRepository,
            ExpedienteRepository expedienteRepository,
            BeneficiarioRepository beneficiarioRepository,
            BeneficiarioExpedienteRepository asociacionRepository,
            AuditoriaJudicialService auditoria,
            @Autowired(required = false) AuditoriaJudicialRepository auditoriaRepository,
            OutboxService outboxService,
            ObjectMapper objectMapper) {
        this.solicitudRepository = solicitudRepository;
        this.depositoRepository = depositoRepository;
        this.versionRepository = versionRepository;
        this.historialRepository = historialRepository;
        this.expedienteRepository = expedienteRepository;
        this.beneficiarioRepository = beneficiarioRepository;
        this.asociacionRepository = asociacionRepository;
        this.auditoria = auditoria;
        this.auditoriaRepository = auditoriaRepository;
        this.outboxService = outboxService;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.depositoPayloadValidator = new DepositoSolicitudPayloadValidator(this.objectMapper);
    }

    /**
     * CU-06: Registra una nueva solicitud de cambio verificando además las
     * authorities del actor.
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
     * El usuario registrador se extrae siempre del JWT (sub), nunca del request
     * body.
     */
    @Transactional
    public SolicitudCambioResponse registrar(RegistrarSolicitudCambioRequest req,
            UUID idUsuarioRegistra, String direccionIp) {
        if (req == null || req.tipoCambio() == null) {
            throw new IllegalArgumentException("Los datos de la solicitud y el tipo de cambio son obligatorios");
        }
        if (idUsuarioRegistra == null) {
            throw new IllegalArgumentException("El identificador del usuario solicitante es obligatorio");
        }
        // TASK-77J: contención del registro de anulaciones. Se rechaza en el servicio (cualquier ruta, incluida la
        // invocación directa) antes de leer o bloquear el depósito y de cualquier escritura, auditoría u Outbox.
        // El permiso de registro (versión con autoridades) se sigue verificando antes.
        if (req.tipoCambio() == TipoCambio.ANULACION_DEPOSITO) {
            throw new OperacionSuspendidaException(MENSAJE_REGISTRO_ANULACION_SUSPENDIDO);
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

        String hashNormalizado = normalizarYValidarHashSubsanacion(false, req.documentoHashSha256());

        return switch (req.tipoCambio()) {
            case ALTA_DEPOSITO -> registrarAltaDepositoInterna(
                    req, idUsuarioRegistra, direccionIp, hashNormalizado);
            case MODIFICACION_DEPOSITO, ANULACION_DEPOSITO -> registrarMutacionDepositoInterna(
                    req, idUsuarioRegistra, direccionIp, hashNormalizado);
            case REVOCACION_ASOCIACION -> throw new IllegalStateException("Tipo inesperado en flujo de depósito");
        };
    }

    private SolicitudCambioResponse registrarAltaDepositoInterna(RegistrarSolicitudCambioRequest req,
            UUID idUsuarioRegistra,
            String direccionIp,
            String hashNormalizado) {
        if (req.idDeposito() != null) {
            throw new IllegalArgumentException(
                    "ALTA_DEPOSITO no debe especificar idDeposito porque el depósito aún no ha sido creado");
        }
        if (req.idExpediente() == null || req.idExpediente() <= 0) {
            throw new IllegalArgumentException(
                    "El identificador del expediente (idExpediente) es obligatorio para ALTA_DEPOSITO");
        }
        if (req.datosAnteriores() != null && !req.datosAnteriores().isBlank()) {
            throw new IllegalArgumentException(
                    "ALTA_DEPOSITO no debe incluir datosAnteriores");
        }

        Expediente expediente = expedienteRepository.findById(req.idExpediente())
                .orElseThrow(() -> new ExpedienteNotFoundException(req.idExpediente()));

        var validado = depositoPayloadValidator.validateAndNormalize(
                TipoCambio.ALTA_DEPOSITO, req.datosPropuestos(), expediente.getIdExpediente(), expediente.getAnio());

        // TASK-UX-03 (E): unicidad del número frente a depósitos registrados y altas abiertas, serializada por
        // número mediante un bloqueo transaccional para que dos registros simultáneos no pasen ambos la comprobación.
        // TASK-UX-03C (D1, D2): la aprobación del alta toma el MISMO bloqueo (misma clave normalizada) antes de crear
        // el depósito, y ambas comprobaciones ignoran mayúsculas/minúsculas.
        bloquearNumeroDeposito(validado.numeroDeposito());
        if (depositoRepository.existsByNumeroDepositoIgnoreCase(validado.numeroDeposito())) {
            throw new SolicitudDuplicadaException(
                    "Ya existe un depósito registrado con el número: " + validado.numeroDeposito());
        }
        if (solicitudRepository.existeAltaDepositoAbiertaConNumero(validado.numeroDeposito())) {
            throw new SolicitudDuplicadaException(
                    "Ya existe una solicitud de alta abierta (pendiente u observada) para el número de depósito: "
                            + validado.numeroDeposito());
        }

        if (validado.idBeneficiario() != null) {
            if (beneficiarioRepository == null || asociacionRepository == null) {
                throw new IllegalStateException(
                        "BeneficiarioRepository / BeneficiarioExpedienteRepository no configurados");
            }
            beneficiarioRepository.findById(validado.idBeneficiario())
                    .orElseThrow(() -> new BeneficiarioNotFoundException(validado.idBeneficiario()));
            asociacionRepository.findAsociacionVigenteParaConsulta(
                    expediente.getIdExpediente(),
                    validado.idBeneficiario(),
                    EstadoAsociacion.ACTIVO,
                    Instant.now())
                    .orElseThrow(() -> new AsociacionNoActivaException(
                            validado.idBeneficiario(), expediente.getIdExpediente()));
        }

        SolicitudCambio solicitud = SolicitudCambio.builder()
                .deposito(null)
                .expediente(expediente)
                .idUsuarioRegistra(idUsuarioRegistra)
                .tipoCambio(TipoCambio.ALTA_DEPOSITO)
                .datosAnteriores(null)
                .datosPropuestos(validado.canonicalJson())
                .estadoSolicitud(EstadoSolicitud.PENDIENTE)
                .documentoHashSha256(hashNormalizado)
                .build();

        SolicitudCambio guardada = solicitudRepository.saveAndFlush(solicitud);

        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("idSolicitud", guardada.getIdSolicitudCambio());
        detalle.put("tipo", TipoCambio.ALTA_DEPOSITO.name());
        detalle.put("tipoActuacion", "REGISTRO");
        detalle.put("estadoNuevo", EstadoSolicitud.PENDIENTE.name());
        detalle.put("idExpediente", expediente.getIdExpediente());
        detalle.put("numeroDeposito", validado.numeroDeposito());
        if (hashNormalizado != null) {
            detalle.put("documentoHashSha256", hashNormalizado);
        }
        auditoria.registrar(idUsuarioRegistra, "SOLICITUD_REGISTRADA", "solicitud_cambio",
                String.valueOf(guardada.getIdSolicitudCambio()), toJson(detalle), direccionIp);

        return SolicitudCambioResponse.from(guardada);
    }

    private SolicitudCambioResponse registrarMutacionDepositoInterna(RegistrarSolicitudCambioRequest req,
            UUID idUsuarioRegistra,
            String direccionIp,
            String hashNormalizado) {
        if (req.idDeposito() == null || req.idDeposito() <= 0) {
            throw new IllegalArgumentException(
                    "El identificador del depósito (idDeposito) es obligatorio para " + req.tipoCambio().name());
        }

        DepositoJudicial deposito = depositoRepository.findByIdWithLock(req.idDeposito())
                .orElseThrow(() -> new DepositoNotFoundException(req.idDeposito()));

        Expediente expedienteDeposito = deposito.getExpediente();
        if (req.idExpediente() != null
                && (expedienteDeposito == null
                        || !Objects.equals(expedienteDeposito.getIdExpediente(), req.idExpediente()))) {
            throw new IllegalArgumentException(
                    "El idExpediente indicado no coincide con el expediente del depósito id=" + req.idDeposito());
        }

        EstadoDeposito estadoActual = deposito.getEstadoDeposito();
        if (estadoActual != null && estadoActual.isTerminal()) {
            throw new EstadoInvalidoException(
                    "No se puede solicitar " + req.tipoCambio().name()
                            + " sobre un depósito en estado terminal: " + estadoActual);
        }
        if (req.tipoCambio() == TipoCambio.ANULACION_DEPOSITO
                && estadoActual != null
                && !estadoActual.puedeTransicionarHacia(EstadoDeposito.ANULADO)) {
            throw new EstadoInvalidoException(
                    "El depósito id=" + req.idDeposito() + " en estado " + estadoActual + " no admite anulación");
        }

        var validado = depositoPayloadValidator.validateAndNormalize(
                req.tipoCambio(), req.datosPropuestos(), null);

        // TASK-UX-03C (D5, D2): el número oficial verificado es obligatorio (lo exige el validador) y siempre debe
        // corresponder al depósito objetivo; la comparación no distingue mayúsculas de minúsculas.
        if (req.tipoCambio() == TipoCambio.MODIFICACION_DEPOSITO
                && !mismoNumeroDeposito(validado.numeroDeposito(), deposito.getNumeroDeposito())) {
            throw new IllegalArgumentException(
                    "El número de depósito verificado no corresponde al depósito id=" + req.idDeposito());
        }

        if (solicitudRepository.existsByDeposito_IdDepositoAndTipoCambioInAndEstadoSolicitudIn(
                deposito.getIdDeposito(), TIPOS_DEPOSITO_MUTABLES, ESTADOS_SOLICITUD_ABIERTA)) {
            // TASK-77J: una anulación abierta registrada antes de la suspensión no puede aprobarse, pero el índice
            // uq_solicitud_deposito_abierta sigue impidiendo otra solicitud abierta sobre el depósito. Se indica al
            // usuario la causa concreta y cómo liberarla (rechazar la anulación), sin crear ni modificar nada.
            if (req.tipoCambio() == TipoCambio.MODIFICACION_DEPOSITO
                    && solicitudRepository.existsByDeposito_IdDepositoAndTipoCambioInAndEstadoSolicitudIn(
                            deposito.getIdDeposito(), EnumSet.of(TipoCambio.ANULACION_DEPOSITO),
                            ESTADOS_SOLICITUD_ABIERTA)) {
                throw new SolicitudDuplicadaException(MENSAJE_MODIFICACION_BLOQUEADA_POR_ANULACION);
            }
            throw new SolicitudDuplicadaException(
                    "Ya existe una solicitud abierta (PENDIENTE u OBSERVADA) de modificación o anulación para el depósito id="
                            + deposito.getIdDeposito());
        }

        if (versionRepository == null) {
            throw new IllegalStateException("DepositoVersionRepository no configurado");
        }
        DepositoVersion versionVigente = versionRepository.findVersionVigente(deposito.getIdDeposito())
            .orElseThrow(() -> new EstadoInvalidoException(
                "No existe versión vigente para el depósito id=" + deposito.getIdDeposito()));
        if (versionVigente.getIdVersion() == null) {
            throw new EstadoInvalidoException(
                "La versión vigente del depósito id=" + deposito.getIdDeposito() + " no tiene identificador válido");
        }

        if (req.tipoCambio() == TipoCambio.MODIFICACION_DEPOSITO) {
            exigirCambiosEfectivos(validado.canonicalJson(), versionVigente);
        }

        String snapshotAnterior = construirSnapshotAnteriorDeposito(deposito, versionVigente);

        SolicitudCambio solicitud = SolicitudCambio.builder()
                .deposito(deposito)
                .expediente(expedienteDeposito)
                .idUsuarioRegistra(idUsuarioRegistra)
                .tipoCambio(req.tipoCambio())
                .datosAnteriores(snapshotAnterior)
                .datosPropuestos(validado.canonicalJson())
                .estadoSolicitud(EstadoSolicitud.PENDIENTE)
                .documentoHashSha256(hashNormalizado)
                .build();

        SolicitudCambio guardada = guardarSolicitudDepositoConMapeoDuplicado(solicitud, deposito.getIdDeposito());

        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("idSolicitud", guardada.getIdSolicitudCambio());
        detalle.put("tipo", req.tipoCambio().name());
        detalle.put("tipoActuacion", "REGISTRO");
        detalle.put("estadoNuevo", EstadoSolicitud.PENDIENTE.name());
        detalle.put("idDeposito", deposito.getIdDeposito());
        if (expedienteDeposito != null) {
            detalle.put("idExpediente", expedienteDeposito.getIdExpediente());
        }
        if (hashNormalizado != null) {
            detalle.put("documentoHashSha256", hashNormalizado);
        }
        auditoria.registrar(idUsuarioRegistra, "SOLICITUD_REGISTRADA", "solicitud_cambio",
                String.valueOf(guardada.getIdSolicitudCambio()), toJson(detalle), direccionIp);

        return SolicitudCambioResponse.from(guardada);
    }

    /**
     * TASK-UX-03 (D): una modificación debe cambiar al menos un dato de la versión vigente. Se compara con la misma
     * semántica que aplicará la aprobación (campos opcionales omitidos conservan el valor vigente).
     */
    private void exigirCambiosEfectivos(String datosPropuestosCanonicos, DepositoVersion vigente) {
        var mod = depositoPayloadValidator.parseModificacion(datosPropuestosCanonicos);
        boolean sinCambios = Objects.equals(mod.organoJurisdiccional(), vigente.getOrganoJurisdiccional())
                && Objects.equals(mod.secretario(), vigente.getSecretario())
                && Objects.equals(mod.demandante(), vigente.getDemandante())
                && Objects.equals(mod.demandado(), vigente.getDemandado())
                && Objects.equals(mod.motivoDeposito().resolveAgainst(vigente.getMotivoDeposito()),
                        vigente.getMotivoDeposito())
                && Objects.equals(mod.proveidoArchivoUuid().resolveAgainst(vigente.getProveidoArchivoUuid()),
                        vigente.getProveidoArchivoUuid())
                && Objects.equals(mod.proveidoHashSha256().resolveAgainst(vigente.getProveidoHashSha256()),
                        vigente.getProveidoHashSha256());
        if (sinCambios) {
            throw new IllegalArgumentException(
                    "La solicitud de modificación no contiene cambios respecto de la versión vigente del depósito");
        }
    }

    private SolicitudCambio guardarSolicitudDepositoConMapeoDuplicado(SolicitudCambio solicitud, Long idDeposito) {
        try {
            return solicitudRepository.saveAndFlush(solicitud);
        } catch (DataIntegrityViolationException ex) {
            String msg = ex.getMostSpecificCause() != null ? ex.getMostSpecificCause().getMessage() : null;
            if (msg != null && msg.toLowerCase(Locale.ROOT).contains("uq_solicitud_deposito_abierta")) {
                throw new SolicitudDuplicadaException(
                        "Ya existe una solicitud abierta (PENDIENTE u OBSERVADA) de modificación o anulación para el depósito id="
                                + idDeposito);
            }
            throw ex;
        }
    }

    private String construirSnapshotAnteriorDeposito(DepositoJudicial deposito, DepositoVersion versionVigente) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("idDeposito", deposito.getIdDeposito());
        snapshot.put("numeroDeposito", deposito.getNumeroDeposito());
        snapshot.put("depositante", deposito.getDepositante());
        snapshot.put("moneda", deposito.getMoneda());
        snapshot.put("monto", deposito.getMonto());
        snapshot.put("estadoDeposito",
                deposito.getEstadoDeposito() != null ? deposito.getEstadoDeposito().name() : null);
        snapshot.put("idVersionVigente", versionVigente.getIdVersion());
        snapshot.put("organoJurisdiccional", versionVigente.getOrganoJurisdiccional());
        snapshot.put("secretario", versionVigente.getSecretario());
        snapshot.put("demandante", versionVigente.getDemandante());
        snapshot.put("demandado", versionVigente.getDemandado());
        snapshot.put("motivoDeposito", versionVigente.getMotivoDeposito());
        snapshot.put("proveidoArchivoUuid",
            versionVigente.getProveidoArchivoUuid() != null
                ? versionVigente.getProveidoArchivoUuid().toString()
                : null);
        snapshot.put("proveidoHashSha256", versionVigente.getProveidoHashSha256());
        return toJson(snapshot);
    }

    /**
     * Crea una solicitud de revocación de asociación mediante el flujo cuatro ojos
     * (estado inicial PENDIENTE).
     * Adquiere bloqueo pesimista sobre BeneficiarioExpediente y verifica
     * inexistencia de solicitud abierta.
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
     * TASK-RBAC-07: Subsanación explícita y reenvío a PENDIENTE de una solicitud
     * OBSERVADA
     * de tipo REVOCACION_ASOCIACION.
     * - Exclusivo para REVOCACION_ASOCIACION y authority
     * ASOCIACION_REVOCAR_SOLICITAR.
     * - Únicamente el usuario que registró originalmente la solicitud puede
     * subsanarla.
     * - Bloqueo pesimista ordenado solicitud_cambio -> beneficiario_expediente.
     * - Conserva datosPropuestos e historial previo; reintento con idéntico payload
     * es idempotente.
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

        // Reintento idempotente solo cuando ya pasó a PENDIENTE con exactamente la
        // misma subsanación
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
        // Orden estricto de bloqueo: SolicitudCambio (ya bloqueada) ->
        // BeneficiarioExpediente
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

        // No se emite evento Outbox ni se altera la asociación: es transición interna
        // hacia PENDIENTE.
        return SolicitudCambioResponse.from(guardada);
    }

    /**
     * TASK-77H (P1-2): mensaje institucional de la contención de anulaciones. La aprobación de
     * ANULACION_DEPOSITO no aplica todavía el cambio de estado del depósito, por lo que se suspende.
     */
    public static final String MENSAJE_ANULACION_SUSPENDIDA =
            "La aprobación de solicitudes de anulación de depósito está temporalmente suspendida: "
                    + "el sistema todavía no aplica de forma integral el cambio de estado del depósito. "
                    + "La solicitud se mantiene sin cambios; puede observarla o rechazarla.";

    /**
     * TASK-77J: mensaje institucional del registro suspendido de anulaciones. Mientras la aprobación esté
     * suspendida (TASK-77H), registrar una anulación solo crearía una solicitud imposible de aprobar que, además,
     * bloquearía las modificaciones del depósito (una única solicitud abierta por depósito).
     */
    public static final String MENSAJE_REGISTRO_ANULACION_SUSPENDIDO =
            "El registro de solicitudes de anulación de depósito está temporalmente suspendido: "
                    + "el sistema todavía no aplica de forma integral el cambio de estado del depósito. "
                    + "No se registró ninguna solicitud.";

    /**
     * TASK-77J: una anulación abierta anterior a la suspensión ocupa la única solicitud abierta permitida por
     * depósito. Se informa al usuario que debe rechazarse para registrar la modificación.
     */
    public static final String MENSAJE_MODIFICACION_BLOQUEADA_POR_ANULACION =
            "No se puede registrar la modificación: el depósito tiene una solicitud de anulación abierta, registrada "
                    + "antes de la suspensión de anulaciones, que no puede aprobarse. Un validador debe rechazarla "
                    + "para registrar la modificación.";

    /**
     * CU-07: Aprueba una solicitud validando además permisos granulares por tipo de
     * cambio.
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
     * Para REVOCACION_ASOCIACION ejecuta atómicamente la revocación de
     * BeneficiarioExpediente.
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

        // Distinguir reintento idempotente del mismo validador vs repetición terminal
        // inválida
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

        if (solicitud.getEstadoSolicitud() != EstadoSolicitud.PENDIENTE) {
            throw new EstadoInvalidoException(
                    "La solicitud id=" + solicitud.getIdSolicitudCambio()
                            + " debe estar en estado PENDIENTE para aprobarse; estado actual="
                            + solicitud.getEstadoSolicitud());
        }

        // Separación de validadores: quien observó la solicitud no puede aprobarla tras
        // su subsanación
        if (solicitud.fueObservadaPor(idUsuarioValida)) {
            throw new AutoaprobacionException(
                    "El validador que observó previamente la solicitud no puede aprobarla tras su subsanación (separación de validadores)");
        }

        // TASK-77H (P1-2): contención. Aprobar una anulación marcaba la solicitud como APROBADA (con auditoría y
        // evento) sin anular el depósito. Hasta implementar la anulación real se rechaza aquí, en el servicio, antes
        // de cualquier escritura y para cualquier ruta de aprobación (API o invocación directa). Los permisos, la
        // regla de cuatro ojos y las validaciones de estado anteriores conservan su prioridad.
        if (solicitud.getTipoCambio() == TipoCambio.ANULACION_DEPOSITO) {
            throw new OperacionSuspendidaException(MENSAJE_ANULACION_SUSPENDIDA);
        }

        String estadoAnterior = solicitud.getEstadoSolicitud().name();
        Integer rondaActual = solicitud.getRondaRevision() != null ? solicitud.getRondaRevision() : 1;

        if (solicitud.getTipoCambio() == TipoCambio.ALTA_DEPOSITO) {
            return ejecutarAprobacionAltaDeposito(
                    solicitud, idUsuarioValida, direccionIp, estadoAnterior, rondaActual);
        }

        if (solicitud.getTipoCambio() == TipoCambio.MODIFICACION_DEPOSITO) {
            return ejecutarAprobacionModificacionDeposito(
                    solicitud, idUsuarioValida, direccionIp, estadoAnterior, rondaActual);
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
            // Orden estricto de bloqueo: SolicitudCambio (ya bloqueada) ->
            // BeneficiarioExpediente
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

        Map<String, Object> detalleSolicitud = construirDetalleAprobacionSolicitud(
                guardada, estadoAnterior, rondaActual, idUsuarioValida, asociacionBloqueada, null);

        auditoria.registrar(idUsuarioValida, "SOLICITUD_APROBADA", "solicitud_cambio",
                String.valueOf(guardada.getIdSolicitudCambio()), toJson(detalleSolicitud), direccionIp);

        outboxService.registrarEvento("SOLICITUD_APROBADA", "solicitud_cambio",
                String.valueOf(guardada.getIdSolicitudCambio()), toJson(detalleSolicitud));

        return SolicitudCambioResponse.from(guardada);
    }

    /** TASK-UX-03C (D1): clave única del bloqueo por número de depósito (recortada y en mayúsculas). */
    static String claveBloqueoNumeroDeposito(String numeroDeposito) {
        return CLAVE_BLOQUEO_NUMERO_DEPOSITO + numeroDeposito.trim().toUpperCase(java.util.Locale.ROOT);
    }

    private void bloquearNumeroDeposito(String numeroDeposito) {
        solicitudRepository.bloquearClaveTransaccional(claveBloqueoNumeroDeposito(numeroDeposito));
    }

    /** TASK-UX-03C (D2, D5): comparación del número oficial sin distinguir mayúsculas ni espacios extremos. */
    static boolean mismoNumeroDeposito(String a, String b) {
        return a != null && b != null && a.trim().equalsIgnoreCase(b.trim());
    }

    private SolicitudCambioResponse ejecutarAprobacionAltaDeposito(SolicitudCambio solicitud,
            UUID idUsuarioValida,
            String direccionIp,
            String estadoAnterior,
            Integer rondaActual) {
        if (solicitud.getDeposito() != null) {
            throw new EstadoInvalidoException(
                    "La solicitud ALTA_DEPOSITO id=" + solicitud.getIdSolicitudCambio()
                            + " ya tiene un depósito asociado");
        }
        if (solicitud.getExpediente() == null || solicitud.getExpediente().getIdExpediente() == null) {
            throw new IllegalStateException(
                    "La solicitud ALTA_DEPOSITO id=" + solicitud.getIdSolicitudCambio()
                            + " no referencia un expediente válido");
        }

        Expediente expediente = expedienteRepository.findById(solicitud.getExpediente().getIdExpediente())
                .orElseThrow(() -> new ExpedienteNotFoundException(solicitud.getExpediente().getIdExpediente()));

        DepositoSolicitudPayloadValidator.AltaDepositoData altaData = depositoPayloadValidator
                .parseAlta(solicitud.getDatosPropuestos(), expediente.getIdExpediente());

        Beneficiario beneficiario = null;
        if (altaData.idBeneficiario() != null) {
            if (beneficiarioRepository == null || asociacionRepository == null) {
                throw new IllegalStateException(
                        "BeneficiarioRepository / BeneficiarioExpedienteRepository no configurados");
            }
            beneficiario = beneficiarioRepository.findById(altaData.idBeneficiario())
                    .orElseThrow(() -> new BeneficiarioNotFoundException(altaData.idBeneficiario()));

            // Resolver solo ID escalar antes del bloqueo para que findByIdWithLock hidrate
            // siempre
            // desde PostgreSQL el estado comiteado más reciente y no reutilice entidad en
            // caché L1.
            Long idRelacionVigente = asociacionRepository.findIdAsociacionVigenteParaConsulta(
                    expediente.getIdExpediente(),
                    altaData.idBeneficiario(),
                    EstadoAsociacion.ACTIVO,
                    Instant.now())
                    .orElseThrow(() -> new AsociacionNoActivaException(
                            altaData.idBeneficiario(), expediente.getIdExpediente()));

            // Orden estricto de bloqueo: SolicitudCambio (ya bloqueada) ->
            // BeneficiarioExpediente
            BeneficiarioExpediente asociacionBloqueada = asociacionRepository
                    .findByIdWithLock(idRelacionVigente)
                    .orElseThrow(() -> new AsociacionNotFoundException(idRelacionVigente));

            if (!asociacionBloqueada.isVigenteParaConsulta(Instant.now())) {
                throw new AsociacionNoActivaException(
                        altaData.idBeneficiario(), expediente.getIdExpediente());
            }
        }

        // TASK-UX-03C (D1): mismo bloqueo transaccional por número que el registro de altas. Se toma después de los
        // bloqueos de fila (solicitud -> asociación) y ningún flujo los pide en orden inverso, de modo que no
        // introduce ciclos de espera. Con el bloqueo tomado, la comprobación y la inserción del depósito no se
        // intercalan con el registro ni con la aprobación de otra alta del mismo número (sin distinguir mayúsculas).
        bloquearNumeroDeposito(altaData.numeroDeposito());
        if (depositoRepository.existsByNumeroDepositoIgnoreCase(altaData.numeroDeposito())) {
            throw new SolicitudDuplicadaException(
                    "Ya existe un depósito registrado con el número: " + altaData.numeroDeposito());
        }

        if (versionRepository == null || historialRepository == null) {
            throw new IllegalStateException(
                    "DepositoVersionRepository / HistorialDepositoRepository no configurados");
        }

        DepositoJudicial nuevoDeposito = DepositoJudicial.builder()
                .expediente(expediente)
                .beneficiario(beneficiario)
                .numeroDeposito(altaData.numeroDeposito())
                .depositante(altaData.depositante())
                .moneda(altaData.moneda())
                .monto(altaData.monto())
                .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
                .fechaEmision(altaData.fechaEmision())
                .build();
        DepositoJudicial depositoGuardado = guardarDepositoConMapeoDuplicado(
                nuevoDeposito, altaData.numeroDeposito());

        DepositoVersion versionInicial = DepositoVersion.builder()
                .deposito(depositoGuardado)
                .numeroDeposito(depositoGuardado.getNumeroDeposito())
                .depositante(depositoGuardado.getDepositante())
                .moneda(depositoGuardado.getMoneda())
                .monto(depositoGuardado.getMonto())
                .organoJurisdiccional(altaData.organoJurisdiccional())
                .secretario(altaData.secretario())
                .demandante(altaData.demandante())
                .demandado(altaData.demandado())
                .motivoDeposito(altaData.motivoDeposito())
                .proveidoArchivoUuid(altaData.proveidoArchivoUuid())
                .proveidoHashSha256(altaData.proveidoHashSha256())
                .esVigente(true)
                .build();
        versionRepository.save(versionInicial);

        HistorialDeposito historialInicial = HistorialDeposito.builder()
                .deposito(depositoGuardado)
                .idUsuario(idUsuarioValida)
                .idSolicitudCambio(solicitud.getIdSolicitudCambio())
                .estadoAnterior(null)
                .estadoNuevo(EstadoDeposito.PENDIENTE_PROVEIDO.name())
                .observacion("Alta de depósito aprobada mediante solicitud #" + solicitud.getIdSolicitudCambio())
                .build();
        historialRepository.save(historialInicial);

        solicitud.setDeposito(depositoGuardado);
        solicitud.resolver(EstadoSolicitud.APROBADA, idUsuarioValida, null);
        SolicitudCambio guardada = solicitudRepository.saveAndFlush(solicitud);

        Map<String, Object> detalleDepositoAuditoria = new LinkedHashMap<>();
        detalleDepositoAuditoria.put("idDeposito", depositoGuardado.getIdDeposito());
        detalleDepositoAuditoria.put("numero", depositoGuardado.getNumeroDeposito());
        detalleDepositoAuditoria.put("monto", depositoGuardado.getMonto());
        detalleDepositoAuditoria.put("moneda", depositoGuardado.getMoneda());
        detalleDepositoAuditoria.put("estado", depositoGuardado.getEstadoDeposito().name());
        detalleDepositoAuditoria.put("idExpediente", expediente.getIdExpediente());
        detalleDepositoAuditoria.put("idSolicitudCambio", guardada.getIdSolicitudCambio());
        if (guardada.getIdUsuarioRegistra() != null) {
            detalleDepositoAuditoria.put("idUsuarioSolicita", guardada.getIdUsuarioRegistra().toString());
        }
        if (idUsuarioValida != null) {
            detalleDepositoAuditoria.put("idUsuarioValida", idUsuarioValida.toString());
        }

        auditoria.registrar(
                idUsuarioValida,
                "DEPOSITO_REGISTRADO",
                "deposito_judicial",
                String.valueOf(depositoGuardado.getIdDeposito()),
                toJson(detalleDepositoAuditoria),
                direccionIp);

        Map<String, Object> detalleSolicitud = construirDetalleAprobacionSolicitud(
                guardada, estadoAnterior, rondaActual, idUsuarioValida, null, depositoGuardado.getIdDeposito());

        auditoria.registrar(
                idUsuarioValida,
                "SOLICITUD_APROBADA",
                "solicitud_cambio",
                String.valueOf(guardada.getIdSolicitudCambio()),
                toJson(detalleSolicitud),
                direccionIp);

        Map<String, Object> payloadDepositoOutbox = new LinkedHashMap<>();
        payloadDepositoOutbox.put("idDeposito", depositoGuardado.getIdDeposito());
        payloadDepositoOutbox.put("numero", depositoGuardado.getNumeroDeposito());
        payloadDepositoOutbox.put("monto", depositoGuardado.getMonto());
        payloadDepositoOutbox.put("moneda", depositoGuardado.getMoneda());
        payloadDepositoOutbox.put("estado", depositoGuardado.getEstadoDeposito().name());

        outboxService.registrarEvento(
                "DEPOSITO_REGISTRADO",
                "deposito_judicial",
                String.valueOf(depositoGuardado.getIdDeposito()),
                toJson(payloadDepositoOutbox));

        outboxService.registrarEvento(
                "SOLICITUD_APROBADA",
                "solicitud_cambio",
                String.valueOf(guardada.getIdSolicitudCambio()),
                toJson(detalleSolicitud));

        return SolicitudCambioResponse.from(guardada);
    }

    private SolicitudCambioResponse ejecutarAprobacionModificacionDeposito(SolicitudCambio solicitud,
            UUID idUsuarioValida,
            String direccionIp,
            String estadoAnterior,
            Integer rondaActual) {
        Long idDeposito = solicitudRepository
                .findIdDepositoByIdSolicitudCambio(solicitud.getIdSolicitudCambio())
                .orElseThrow(() -> new IllegalStateException(
                        "La solicitud MODIFICACION_DEPOSITO id=" + solicitud.getIdSolicitudCambio()
                                + " no referencia un depósito válido"));

        // Orden global estricto de bloqueo: SolicitudCambio (ya bloqueada) -> DepositoJudicial
        // Se usa idDeposito escalar previo para evitar hidratar DepositoJudicial en caché L1 antes de FOR UPDATE.
        DepositoJudicial deposito = depositoRepository.findByIdWithLock(idDeposito)
                .orElseThrow(() -> new DepositoNotFoundException(idDeposito));

        EstadoDeposito estadoActual = deposito.getEstadoDeposito();
        if (estadoActual != null && estadoActual.isTerminal()) {
            throw new EstadoInvalidoException(
                    "No se puede aprobar MODIFICACION_DEPOSITO sobre un depósito en estado terminal: " + estadoActual);
        }

        DepositoSolicitudPayloadValidator.ModificacionDepositoData modData = depositoPayloadValidator
                .parseModificacion(solicitud.getDatosPropuestos());

        if (versionRepository == null || historialRepository == null) {
            throw new IllegalStateException(
                    "DepositoVersionRepository / HistorialDepositoRepository no configurados");
        }

        DepositoVersion versionVigenteActual = versionRepository.findVersionVigente(idDeposito)
                .orElseThrow(() -> new EstadoInvalidoException(
                        "No existe versión vigente actual para el depósito id=" + idDeposito));

        Long idVersionBaseSnapshot = extraerIdVersionVigenteSnapshot(solicitud.getDatosAnteriores());
        if (idVersionBaseSnapshot == null
                || !Objects.equals(idVersionBaseSnapshot, versionVigenteActual.getIdVersion())) {
            throw new EstadoInvalidoException(
                    "La versión vigente del depósito cambió desde que se registró la solicitud (base="
                            + idVersionBaseSnapshot + ", actual=" + versionVigenteActual.getIdVersion() + ")");
        }

        validarConsistenciaFinanciera(deposito, versionVigenteActual);

        versionVigenteActual.desactivarVigencia();
        versionRepository.saveAndFlush(versionVigenteActual);

        DepositoVersion nuevaVersion = DepositoVersion.builder()
                .deposito(deposito)
                .numeroDeposito(versionVigenteActual.getNumeroDeposito())
                .depositante(versionVigenteActual.getDepositante())
                .moneda(versionVigenteActual.getMoneda())
                .monto(versionVigenteActual.getMonto())
                .organoJurisdiccional(modData.organoJurisdiccional())
                .secretario(modData.secretario())
                .demandante(modData.demandante())
                .demandado(modData.demandado())
                .motivoDeposito(modData.motivoDeposito().resolveAgainst(versionVigenteActual.getMotivoDeposito()))
                .proveidoArchivoUuid(
                        modData.proveidoArchivoUuid().resolveAgainst(versionVigenteActual.getProveidoArchivoUuid()))
                .proveidoHashSha256(
                        modData.proveidoHashSha256().resolveAgainst(versionVigenteActual.getProveidoHashSha256()))
                .esVigente(true)
                .build();
        DepositoVersion versionGuardada = versionRepository.saveAndFlush(nuevaVersion);

        String estadoNombre = estadoActual != null ? estadoActual.name() : null;
        HistorialDeposito historialCambio = HistorialDeposito.builder()
                .deposito(deposito)
                .idUsuario(idUsuarioValida)
                .idSolicitudCambio(solicitud.getIdSolicitudCambio())
                .estadoAnterior(estadoNombre)
                .estadoNuevo(estadoNombre)
                .observacion("Modificación administrativa aprobada mediante solicitud #"
                        + solicitud.getIdSolicitudCambio() + ": " + modData.motivoCambio())
                .build();
        historialRepository.save(historialCambio);

        solicitud.resolver(EstadoSolicitud.APROBADA, idUsuarioValida, null);
        SolicitudCambio guardada = solicitudRepository.saveAndFlush(solicitud);

        Map<String, Object> detalleVersionAuditoria = new LinkedHashMap<>();
        detalleVersionAuditoria.put("idDeposito", deposito.getIdDeposito());
        detalleVersionAuditoria.put("idVersion", versionGuardada.getIdVersion());
        detalleVersionAuditoria.put("idVersionAnterior", versionVigenteActual.getIdVersion());
        detalleVersionAuditoria.put("idSolicitudCambio", guardada.getIdSolicitudCambio());
        detalleVersionAuditoria.put("numeroDeposito", versionGuardada.getNumeroDeposito());
        if (estadoNombre != null) {
            detalleVersionAuditoria.put("estadoDeposito", estadoNombre);
        }
        detalleVersionAuditoria.put("motivoCambio", modData.motivoCambio());
        if (guardada.getIdUsuarioRegistra() != null) {
            detalleVersionAuditoria.put("idUsuarioSolicita", guardada.getIdUsuarioRegistra().toString());
        }
        if (idUsuarioValida != null) {
            detalleVersionAuditoria.put("idUsuarioValida", idUsuarioValida.toString());
        }

        auditoria.registrar(
                idUsuarioValida,
                "DEPOSITO_VERSIONADO",
                "deposito_judicial",
                String.valueOf(deposito.getIdDeposito()),
                toJson(detalleVersionAuditoria),
                direccionIp);

        Map<String, Object> detalleSolicitud = construirDetalleAprobacionSolicitud(
                guardada, estadoAnterior, rondaActual, idUsuarioValida, null, deposito.getIdDeposito());

        auditoria.registrar(
                idUsuarioValida,
                "SOLICITUD_APROBADA",
                "solicitud_cambio",
                String.valueOf(guardada.getIdSolicitudCambio()),
                toJson(detalleSolicitud),
                direccionIp);

        Map<String, Object> payloadVersionOutbox = new LinkedHashMap<>();
        payloadVersionOutbox.put("idVersion", versionGuardada.getIdVersion());
        payloadVersionOutbox.put("idVersionAnterior", versionVigenteActual.getIdVersion());
        payloadVersionOutbox.put("idDeposito", deposito.getIdDeposito());
        payloadVersionOutbox.put("idSolicitudCambio", guardada.getIdSolicitudCambio());
        payloadVersionOutbox.put("numeroDeposito", versionGuardada.getNumeroDeposito());
        payloadVersionOutbox.put("monto", versionGuardada.getMonto());
        payloadVersionOutbox.put("moneda", versionGuardada.getMoneda());
        payloadVersionOutbox.put("estadoDeposito", estadoNombre);
        payloadVersionOutbox.put("motivoCambio", modData.motivoCambio());

        outboxService.registrarEvento(
                "DEPOSITO_VERSIONADO",
                "deposito_judicial",
                String.valueOf(deposito.getIdDeposito()),
                toJson(payloadVersionOutbox));

        outboxService.registrarEvento(
                "SOLICITUD_APROBADA",
                "solicitud_cambio",
                String.valueOf(guardada.getIdSolicitudCambio()),
                toJson(detalleSolicitud));

        return SolicitudCambioResponse.from(guardada);
    }

    private Long extraerIdVersionVigenteSnapshot(String datosAnteriores) {
        if (datosAnteriores == null || datosAnteriores.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(datosAnteriores);
            JsonNode idNode = node != null ? node.get("idVersionVigente") : null;
            if (idNode == null || idNode.isNull() || !idNode.isIntegralNumber() || !idNode.canConvertToLong()) {
                return null;
            }
            long id = idNode.longValue();
            return id > 0 ? id : null;
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private void validarConsistenciaFinanciera(DepositoJudicial deposito, DepositoVersion versionVigente) {
        boolean numeroIgual = deposito.getNumeroDeposito() != null
                && Objects.equals(deposito.getNumeroDeposito(), versionVigente.getNumeroDeposito());
        boolean depositanteIgual = deposito.getDepositante() != null
                && Objects.equals(deposito.getDepositante(), versionVigente.getDepositante());
        boolean monedaIgual = deposito.getMoneda() != null
                && Objects.equals(deposito.getMoneda(), versionVigente.getMoneda());
        boolean montoIgual = deposito.getMonto() != null
                && versionVigente.getMonto() != null
                && deposito.getMonto().compareTo(versionVigente.getMonto()) == 0;
        if (!numeroIgual || !depositanteIgual || !monedaIgual || !montoIgual) {
            throw new EstadoInvalidoException(
                    "Inconsistencia financiera detectada entre deposito_judicial y la versión vigente actual para el depósito id="
                            + deposito.getIdDeposito());
        }
    }

    private DepositoJudicial guardarDepositoConMapeoDuplicado(DepositoJudicial nuevoDeposito, String numeroDeposito) {
        try {
            return depositoRepository.saveAndFlush(nuevoDeposito);
        } catch (DataIntegrityViolationException ex) {
            if (PostgresUniqueConflictDetector.isDepositoNumeroUniqueViolation(ex)) {
                throw new SolicitudDuplicadaException(
                        "Ya existe un depósito registrado con el número: " + numeroDeposito);
            }
            throw ex;
        }
    }

    private Map<String, Object> construirDetalleAprobacionSolicitud(SolicitudCambio guardada,
            String estadoAnterior,
            Integer rondaActual,
            UUID idUsuarioValida,
            BeneficiarioExpediente asociacionBloqueada,
            Long idDepositoCreado) {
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
        if (idDepositoCreado != null) {
            detalleSolicitud.put("idDeposito", idDepositoCreado);
        }
        return detalleSolicitud;
    }

    /**
     * CU-06: Observa la solicitud validando además permisos granulares por tipo de
     * cambio.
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
     * CU-06: Observa la solicitud con motivo obligatorio (vuelve a OBSERVADA para
     * corrección).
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
     * CU-06: Rechaza la solicitud validando además permisos granulares por tipo de
     * cambio.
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
     * CU-06: Rechaza la solicitud con motivo obligatorio (estado terminal
     * RECHAZADA).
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
     * <p>
     * Aplica RBAC en SQL antes de paginar: solo se incluyen los {@code TipoCambio}
     * autorizados por las authorities del actor. Si se indica un
     * {@code tipoCambioFiltro},
     * se verifica que el actor tenga permiso sobre ese tipo antes de restringir la
     * consulta.
     *
     * @param actorAuthorities authorities del usuario autenticado.
     * @param page             índice 0-based de la página solicitada.
     * @param size             tamaño de página (1-100).
     * @param tipoCambioFiltro filtro opcional por tipo de cambio; {@code null}
     *                         devuelve todos los autorizados.
     * @return página de solicitudes en estado {@code PENDIENTE} visible para el
     *         actor.
     * @throws AccessDeniedException si el actor no tiene authorities de validación
     *                               o solicita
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
        return enriquecerRevision(solicitud, SolicitudCambioResponse.from(solicitud));
    }

    /**
     * TASK-77G (P1-1): datos de revisión para el validador, calculados en el servidor y en solo lectura.
     * <ul>
     *   <li>MODIFICACION_DEPOSITO: si la versión base capturada al registrar sigue siendo la vigente.</li>
     *   <li>ALTA/MODIFICACION/ANULACION: beneficiario vinculado (nombre y DNI enmascarado). En ALTA se toma del
     *       {@code idBeneficiario} persistido en datosPropuestos; en las demás, del propio depósito.</li>
     * </ul>
     * No modifica entidades, no audita ni publica eventos.
     */
    private SolicitudCambioResponse enriquecerRevision(SolicitudCambio solicitud, SolicitudCambioResponse base) {
        TipoCambio tipo = solicitud.getTipoCambio();
        if (tipo != TipoCambio.ALTA_DEPOSITO
                && tipo != TipoCambio.MODIFICACION_DEPOSITO
                && tipo != TipoCambio.ANULACION_DEPOSITO) {
            return base;
        }
        Boolean versionBaseVigente = null;
        if (tipo == TipoCambio.MODIFICACION_DEPOSITO) {
            Long idVersionBase = extraerIdVersionVigenteSnapshot(solicitud.getDatosAnteriores());
            DepositoJudicial deposito = solicitud.getDeposito();
            if (idVersionBase == null || deposito == null || versionRepository == null) {
                versionBaseVigente = Boolean.FALSE;
            } else {
                versionBaseVigente = versionRepository.findVersionVigente(deposito.getIdDeposito())
                        .map(v -> Objects.equals(v.getIdVersion(), idVersionBase))
                        .orElse(Boolean.FALSE);
            }
        }
        Beneficiario beneficiario = null;
        if (tipo == TipoCambio.ALTA_DEPOSITO) {
            Long idBeneficiario = extraerIdBeneficiarioPropuesto(solicitud.getDatosPropuestos());
            if (idBeneficiario != null && beneficiarioRepository != null) {
                beneficiario = beneficiarioRepository.findById(idBeneficiario).orElse(null);
            }
        } else if (solicitud.getDeposito() != null) {
            beneficiario = solicitud.getDeposito().getBeneficiario();
        }
        String nombre = null;
        String dniEnmascarado = null;
        if (beneficiario != null) {
            String nombres = beneficiario.getNombres() != null ? beneficiario.getNombres().trim() : "";
            String apellidos = beneficiario.getApellidos() != null ? beneficiario.getApellidos().trim() : "";
            String completo = (nombres + " " + apellidos).trim();
            nombre = completo.isEmpty() ? null : completo;
            dniEnmascarado = enmascararDni(beneficiario.getDni());
        }
        return base.conRevision(versionBaseVigente, nombre, dniEnmascarado);
    }

    private Long extraerIdBeneficiarioPropuesto(String datosPropuestos) {
        if (datosPropuestos == null || datosPropuestos.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(datosPropuestos);
            JsonNode idNode = node != null ? node.get("idBeneficiario") : null;
            if (idNode == null || !idNode.isIntegralNumber() || !idNode.canConvertToLong()) {
                return null;
            }
            long id = idNode.longValue();
            return id > 0 ? id : null;
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    /** Enmascara el DNI conservando solo los cuatro últimos caracteres. */
    static String enmascararDni(String dni) {
        String limpio = dni != null ? dni.trim() : "";
        if (limpio.isEmpty()) {
            return null;
        }
        return limpio.length() <= 4 ? "****" : "****" + limpio.substring(limpio.length() - 4);
    }

    /**
     * TASK-RBAC-07: Consulta el historial cronológico inmutable de actuaciones
     * registrado
     * en auditoria_judicial para la solicitud indicada (sin exponer IP ni datos
     * sensibles).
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
     * CU-07: Valida que el validador sea diferente al registrador y al subsanador
     * (cuatro ojos).
     * Esta restricción también la protege el CHECK de PostgreSQL
     * 'chk_solicitud_cuatro_ojos'.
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
                aud.getFechaOperacion());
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
