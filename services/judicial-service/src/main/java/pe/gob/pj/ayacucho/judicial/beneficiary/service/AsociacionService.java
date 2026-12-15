package pe.gob.pj.ayacucho.judicial.beneficiary.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.AsociacionResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.CrearAsociacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.ExpedienteValidator;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.validation.ValidacionTextoJudicial;
import pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionDuplicadaException;
import pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionNoActivaException;
import pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.ExpedienteNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * CU-03: Vinculación temporal de beneficiarios con expedientes.
 * Controla asociación, desvinculación ordinaria (INACTIVO) y consultas de historial.
 * La revocación extraordinaria (REVOCADO) se canaliza exclusivamente vía flujo cuatro ojos
 * en SolicitudCambioService (TASK-RBAC-04).
 */
@Service
@Transactional(readOnly = true)
public class AsociacionService {

    private static final int MAX_MOTIVO_LENGTH = 500;

    private final BeneficiarioExpedienteRepository asociacionRepository;
    private final BeneficiarioRepository beneficiarioRepository;
    private final ExpedienteRepository expedienteRepository;
    private final AuditoriaJudicialService auditoria;
    private final ObjectMapper objectMapper;

    public AsociacionService(BeneficiarioExpedienteRepository asociacionRepository,
                             BeneficiarioRepository beneficiarioRepository,
                             ExpedienteRepository expedienteRepository,
                             AuditoriaJudicialService auditoria) {
        this(asociacionRepository, beneficiarioRepository, expedienteRepository, auditoria, new ObjectMapper());
    }

    @Autowired
    public AsociacionService(BeneficiarioExpedienteRepository asociacionRepository,
                             BeneficiarioRepository beneficiarioRepository,
                             ExpedienteRepository expedienteRepository,
                             AuditoriaJudicialService auditoria,
                             ObjectMapper objectMapper) {
        this.asociacionRepository = asociacionRepository;
        this.beneficiarioRepository = beneficiarioRepository;
        this.expedienteRepository = expedienteRepository;
        this.auditoria = auditoria;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    /**
     * Crea una asociación activa y autorizada entre beneficiario y expediente.
     * Verifica previamente que no exista ya una asociación ACTIVA (protección doble: app + índice DB).
     */
    @Transactional
    public AsociacionResponse crear(CrearAsociacionRequest req,
                                    UUID idUsuario, String direccionIp) {
        // TASK-UX-03 (C): la relación es un código controlado (mayúsculas y guion bajo), no texto arbitrario.
        String relacion = ValidacionTextoJudicial.normalizarRelacionExpediente(req.relacionExpediente());
        // TASK-UX-03C (D4): la observación (opcional) cumple la misma regla de texto que el formulario.
        ValidacionTextoJudicial.exigirTextoInstitucionalOpcional("observacion", req.observacion());

        var beneficiario = beneficiarioRepository.findById(req.idBeneficiario())
            .orElseThrow(() -> new BeneficiarioNotFoundException(req.idBeneficiario()));
        var expediente = expedienteRepository.findById(req.idExpediente())
            .orElseThrow(() -> new ExpedienteNotFoundException(req.idExpediente()));

        // TASK-UX-03C (D5): los IDs deben corresponder SIEMPRE a los registros que el usuario verificó en pantalla.
        // Los identificadores verificados son obligatorios (también se valida aquí por si el servicio se invoca sin
        // pasar por la validación del controlador).
        if (req.numeroExpedienteVerificado() == null || req.numeroExpedienteVerificado().isBlank()) {
            throw new IllegalArgumentException("El número de expediente verificado es obligatorio");
        }
        if (req.dniBeneficiarioVerificado() == null || req.dniBeneficiarioVerificado().isBlank()) {
            throw new IllegalArgumentException("El DNI verificado del beneficiario es obligatorio");
        }
        if (!ExpedienteValidator.normalizar(req.numeroExpedienteVerificado())
                .equals(ExpedienteValidator.normalizar(expediente.getNumeroExpediente()))) {
            throw new IllegalArgumentException(
                "El expediente indicado no corresponde al número de expediente verificado");
        }
        if (!req.dniBeneficiarioVerificado().trim().equals(beneficiario.getDni())) {
            throw new IllegalArgumentException(
                "El beneficiario indicado no corresponde al DNI verificado");
        }

        // Protección en capa de aplicación (el índice DB también lo garantiza)
        asociacionRepository.findAsociacionActiva(req.idExpediente(), req.idBeneficiario())
            .ifPresent(a -> {
                throw new AsociacionDuplicadaException(req.idBeneficiario(), req.idExpediente());
            });

        Instant ahora = Instant.now();
        BeneficiarioExpediente asociacion = BeneficiarioExpediente.builder()
            .beneficiario(beneficiario)
            .expediente(expediente)
            .relacionExpediente(relacion)
            .fechaInicio(req.fechaInicio() != null ? req.fechaInicio() : ahora)
            .fechaFin(req.fechaFin())
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .autorizado(true)
            .observacion(req.observacion())
            .idUsuarioRegistra(idUsuario)
            .build();

        BeneficiarioExpediente guardada = asociacionRepository.save(asociacion);

        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("idBeneficiario", req.idBeneficiario());
        detalle.put("idExpediente", req.idExpediente());
        if (idUsuario != null) {
            detalle.put("idUsuarioRegistra", idUsuario.toString());
        }
        auditoria.registrar(idUsuario, "ASOCIACION_CREADA", "beneficiario_expediente",
            String.valueOf(guardada.getIdRelacion()), toJson(detalle), direccionIp);

        return AsociacionResponse.from(guardada);
    }

    /**
     * Finaliza la asociación (INACTIVO) por conclusión normal del proceso.
     * Operación ordinaria distinta a revocar (REVOCADO vía cuatro ojos);
     * utiliza bloqueo pesimista para serializarse con solicitudes/aprobaciones concurrentes.
     */
    @Transactional
    public AsociacionResponse desvincular(Long idRelacion, String motivo,
                                          UUID idUsuario, String direccionIp) {
        String motivoLimpio = validarMotivo(motivo, "El motivo de desvinculación es obligatorio");
        BeneficiarioExpediente asociacion = asociacionRepository.findByIdWithLock(idRelacion)
            .orElseThrow(() -> new AsociacionNotFoundException(idRelacion));
        if (asociacion.getEstadoAsociacion() != EstadoAsociacion.ACTIVO) {
            throw new AsociacionNoActivaException("La asociación id=" + idRelacion + " no está activa");
        }
        asociacion.desvincular(motivoLimpio, Instant.now());
        BeneficiarioExpediente guardada = asociacionRepository.save(asociacion);

        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("motivo", motivoLimpio);
        detalle.put("estadoFinal", EstadoAsociacion.INACTIVO.name());
        auditoria.registrar(idUsuario, "ASOCIACION_DESVINCULADA", "beneficiario_expediente",
            String.valueOf(idRelacion), toJson(detalle), direccionIp);

        return AsociacionResponse.from(guardada);
    }

    /**
     * Consulta una asociación por identificador único.
     */
    public AsociacionResponse buscarPorId(Long idRelacion) {
        BeneficiarioExpediente asociacion = asociacionRepository.findById(idRelacion)
            .orElseThrow(() -> new AsociacionNotFoundException(idRelacion));
        return AsociacionResponse.from(asociacion);
    }

    /**
     * Historial de asociaciones de un beneficiario en un expediente.
     */
    public List<AsociacionResponse> historial(Long idBeneficiario, Long idExpediente) {
        return asociacionRepository
            .findByBeneficiario_IdBeneficiarioAndExpediente_IdExpedienteOrderByFechaInicioDesc(
                idBeneficiario, idExpediente)
            .stream()
            .map(AsociacionResponse::from)
            .collect(Collectors.toList());
    }

    /**
     * Lista asociaciones vinculadas a un expediente judicial ordenadas cronológicamente.
     */
    public List<AsociacionResponse> listarPorExpediente(Long idExpediente) {
        if (!expedienteRepository.existsById(idExpediente)) {
            throw new ExpedienteNotFoundException(idExpediente);
        }
        return asociacionRepository.findByExpediente_IdExpedienteOrderByFechaInicioDesc(idExpediente)
            .stream()
            .map(AsociacionResponse::from)
            .collect(Collectors.toList());
    }

    private String validarMotivo(String motivo, String mensajeVacio) {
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

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("No se pudo serializar el detalle de auditoría JSON", ex);
        }
    }
}
