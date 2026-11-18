package pe.gob.pj.ayacucho.judicial.beneficiary.service;

import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.AsociacionResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.CrearAsociacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionDuplicadaException;
import pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionNoActivaException;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.ExpedienteNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * CU-03: Vinculación temporal de beneficiarios con expedientes.
 * Controla asociación, desvinculación y revocación.
 * El índice único parcial 'uq_beneficiario_expediente_activo' en PostgreSQL
 * garantiza que no haya dos asociaciones ACTIVAS simultáneas.
 */
@Service
@Transactional(readOnly = true)
public class AsociacionService {

    private final BeneficiarioExpedienteRepository asociacionRepository;
    private final BeneficiarioRepository beneficiarioRepository;
    private final ExpedienteRepository expedienteRepository;
    private final AuditoriaJudicialService auditoria;

    public AsociacionService(BeneficiarioExpedienteRepository asociacionRepository,
                             BeneficiarioRepository beneficiarioRepository,
                             ExpedienteRepository expedienteRepository,
                             AuditoriaJudicialService auditoria) {
        this.asociacionRepository = asociacionRepository;
        this.beneficiarioRepository = beneficiarioRepository;
        this.expedienteRepository = expedienteRepository;
        this.auditoria = auditoria;
    }

    /**
     * Crea una asociación activa y autorizada entre beneficiario y expediente.
     * Verifica previamente que no exista ya una asociación ACTIVA (protección doble: app + índice DB).
     */
    @Transactional
    public AsociacionResponse crear(CrearAsociacionRequest req,
                                    UUID idUsuario, String direccionIp) {
        var beneficiario = beneficiarioRepository.findById(req.idBeneficiario())
            .orElseThrow(() -> new BeneficiarioNotFoundException(req.idBeneficiario()));
        var expediente = expedienteRepository.findById(req.idExpediente())
            .orElseThrow(() -> new ExpedienteNotFoundException(req.idExpediente()));

        // Protección en capa de aplicación (el índice DB también lo garantiza)
        asociacionRepository.findAsociacionActiva(req.idExpediente(), req.idBeneficiario())
            .ifPresent(a -> {
                throw new AsociacionDuplicadaException(req.idBeneficiario(), req.idExpediente());
            });

        Instant ahora = Instant.now();
        BeneficiarioExpediente asociacion = BeneficiarioExpediente.builder()
            .beneficiario(beneficiario)
            .expediente(expediente)
            .relacionExpediente(req.relacionExpediente())
            .fechaInicio(req.fechaInicio() != null ? req.fechaInicio() : ahora)
            .fechaFin(req.fechaFin())
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .autorizado(true)
            .observacion(req.observacion())
            .build();

        BeneficiarioExpediente guardada = asociacionRepository.save(asociacion);

        auditoria.registrar(idUsuario, "ASOCIACION_CREADA", "beneficiario_expediente",
            String.valueOf(guardada.getIdRelacion()),
            "{\"idBeneficiario\":" + req.idBeneficiario() + ",\"idExpediente\":" + req.idExpediente() + "}",
            direccionIp);

        return AsociacionResponse.from(guardada);
    }

    /**
     * Finaliza la asociación (INACTIVO) por conclusión normal del proceso.
     */
    @Transactional
    public AsociacionResponse desvincular(Long idRelacion, String motivo,
                                          UUID idUsuario, String direccionIp) {
        BeneficiarioExpediente asociacion = buscarAsociacion(idRelacion);
        if (asociacion.getEstadoAsociacion() != EstadoAsociacion.ACTIVO) {
            throw new AsociacionNoActivaException("La asociación id=" + idRelacion + " no está activa");
        }
        asociacion.desvincular(motivo, Instant.now());
        BeneficiarioExpediente guardada = asociacionRepository.save(asociacion);

        auditoria.registrar(idUsuario, "ASOCIACION_DESVINCULADA", "beneficiario_expediente",
            String.valueOf(idRelacion), "{\"motivo\":\"" + motivo + "\"}", direccionIp);

        return AsociacionResponse.from(guardada);
    }

    /**
     * Revoca de forma inmediata la autorización (REVOCADO).
     */
    @Transactional
    public AsociacionResponse revocar(Long idRelacion, String motivo,
                                      UUID idUsuario, String direccionIp) {
        BeneficiarioExpediente asociacion = buscarAsociacion(idRelacion);
        if (asociacion.getEstadoAsociacion() != EstadoAsociacion.ACTIVO) {
            throw new AsociacionNoActivaException("La asociación id=" + idRelacion + " no está activa");
        }
        asociacion.revocar(motivo, Instant.now());
        BeneficiarioExpediente guardada = asociacionRepository.save(asociacion);

        auditoria.registrar(idUsuario, "ASOCIACION_REVOCADA", "beneficiario_expediente",
            String.valueOf(idRelacion), "{\"motivo\":\"" + motivo + "\"}", direccionIp);

        return AsociacionResponse.from(guardada);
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

    private BeneficiarioExpediente buscarAsociacion(Long idRelacion) {
        return asociacionRepository.findById(idRelacion)
            .orElseThrow(() -> new pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionNoActivaException(
                "Asociación no encontrada con id=" + idRelacion));
    }
}
