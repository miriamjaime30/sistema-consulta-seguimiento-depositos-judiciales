package pe.gob.pj.ayacucho.judicial.expediente.service;

import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.domain.ExpedienteValidator;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.expediente.dto.RegistrarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.shared.exception.ExpedienteNotFoundException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * CU-01: Gestión de expedientes judiciales.
 * Registra expedientes, valida formato y unicidad, consulta por id y número.
 */
@Service
@Transactional(readOnly = true)
public class ExpedienteService {

    private final ExpedienteRepository expedienteRepository;
    private final AuditoriaJudicialService auditoria;

    public ExpedienteService(ExpedienteRepository expedienteRepository,
                             AuditoriaJudicialService auditoria) {
        this.expedienteRepository = expedienteRepository;
        this.auditoria = auditoria;
    }

    /**
     * Registra un nuevo expediente judicial.
     * Valida formato del número y coherencia interna antes de persistir.
     */
    @Transactional
    public ExpedienteResponse registrar(RegistrarExpedienteRequest req,
                                        UUID idUsuario, String direccionIp) {
        // 1. Construir entidad provisional para validar coherencia
        Expediente exp = Expediente.builder()
            .numeroExpediente(req.numeroExpediente().trim())
            .anio(req.anio())
            .codigoDistritoJudicial(req.codigoDistritoJudicial().trim())
            .tipoOrgano(req.tipoOrgano().trim())
            .especialidad(req.especialidad().trim())
            .numeroJuzgado(req.numeroJuzgado().trim())
            .estado("EN_TRAMITE")
            .materia(req.materia())
            .juez(req.juez())
            .secretario(req.secretario())
            .build();

        // 2. Validar formato y coherencia del número de expediente
        ExpedienteValidator.validarCoherencia(exp);

        // 3. Verificar unicidad antes de persistir (manejo explícito para mejor error)
        if (expedienteRepository.findByNumeroExpediente(exp.getNumeroExpediente()).isPresent()) {
            throw new DataIntegrityViolationException(
                "Ya existe un expediente con el número: " + exp.getNumeroExpediente());
        }

        // 4. Persistir
        Expediente guardado = expedienteRepository.save(exp);

        // 5. Registrar auditoría
        auditoria.registrar(idUsuario, "EXPEDIENTE_REGISTRADO", "expediente",
            String.valueOf(guardado.getIdExpediente()),
            "{\"numero\":\"" + guardado.getNumeroExpediente() + "\"}",
            direccionIp);

        return ExpedienteResponse.from(guardado);
    }

    /**
     * Busca un expediente por su ID interno.
     */
    public ExpedienteResponse buscarPorId(Long idExpediente) {
        return expedienteRepository.findById(idExpediente)
            .map(ExpedienteResponse::from)
            .orElseThrow(() -> new ExpedienteNotFoundException(idExpediente));
    }

    /**
     * Busca un expediente por su número oficial.
     */
    public ExpedienteResponse buscarPorNumero(String numeroExpediente) {
        return expedienteRepository.findByNumeroExpediente(numeroExpediente)
            .map(ExpedienteResponse::from)
            .orElseThrow(() -> new ExpedienteNotFoundException(numeroExpediente));
    }
}
