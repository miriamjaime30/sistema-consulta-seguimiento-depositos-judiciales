package pe.gob.pj.ayacucho.judicial.deposit.service;

import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.deposit.domain.*;
import pe.gob.pj.ayacucho.judicial.deposit.dto.*;
import pe.gob.pj.ayacucho.judicial.deposit.repository.*;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.exception.DepositoNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.EstadoInvalidoException;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * CU-04: Consulta de depósitos judiciales. El alta directa está retirada (TASK-77F, P0-1):
 *        un depósito oficial solo nace de una ALTA_DEPOSITO aprobada con cuatro ojos.
 * CU-05: Versionamiento de depósitos (historial inmutable).
 *
 * Toda operación que muta datos usa @Transactional para garantizar atomicidad
 * entre deposito_judicial, deposito_version, historial_deposito, auditoria_judicial y outbox_event.
 */
@Service
@Transactional(readOnly = true)
public class DepositoService {

    private final DepositoJudicialRepository depositoRepository;
    private final DepositoVersionRepository versionRepository;
    private final HistorialDepositoRepository historialRepository;
    private final ExpedienteRepository expedienteRepository;
    private final BeneficiarioRepository beneficiarioRepository;
    private final BeneficiarioExpedienteRepository asociacionRepository;
    private final AuditoriaJudicialService auditoria;
    private final OutboxService outboxService;

    public DepositoService(DepositoJudicialRepository depositoRepository,
                           DepositoVersionRepository versionRepository,
                           HistorialDepositoRepository historialRepository,
                           ExpedienteRepository expedienteRepository,
                           BeneficiarioRepository beneficiarioRepository,
                           BeneficiarioExpedienteRepository asociacionRepository,
                           AuditoriaJudicialService auditoria,
                           OutboxService outboxService) {
        this.depositoRepository = depositoRepository;
        this.versionRepository = versionRepository;
        this.historialRepository = historialRepository;
        this.expedienteRepository = expedienteRepository;
        this.beneficiarioRepository = beneficiarioRepository;
        this.asociacionRepository = asociacionRepository;
        this.auditoria = auditoria;
        this.outboxService = outboxService;
    }

    // ── CU-04: Registrar Depósito (alta directa retirada) ─────────────────────

    /**
     * Alta directa de depósitos retirada definitivamente (TASK-77F, P0-1).
     * Rechaza cualquier invocación programática sin interactuar con repositorios, auditoría ni Outbox.
     * Un depósito oficial solo nace de una solicitud {@code ALTA_DEPOSITO} aprobada con cuatro ojos en
     * {@code SolicitudCambioService}.
     *
     * @deprecated Utilizar el flujo cuatro ojos {@code ALTA_DEPOSITO} en {@code SolicitudCambioService}.
     */
    @Deprecated(forRemoval = false)
    public DepositoResponse registrar(RegistrarDepositoRequest req,
                                      UUID idUsuario, String direccionIp) {
        throw new EstadoInvalidoException(
            "El registro directo de depósitos fue retirado. Registre una solicitud ALTA_DEPOSITO en "
                + "/api/v1/solicitudes-cambio; el depósito se crea solo cuando un validador distinto la aprueba.");
    }

    // ── CU-05: Nueva Versión ─────────────────────────────────────────────────

    /**
     * Operación legada de versionamiento directo deshabilitada definitivamente (TASK-JUD-DEP-05).
     * Rechaza cualquier invocación programática sin interactuar con repositorios ni mutar el depósito.
     *
     * @deprecated Utilizar el flujo de cuatro ojos {@code MODIFICACION_DEPOSITO} en {@code SolicitudCambioService}.
     */
    @Deprecated(forRemoval = false)
    public DepositoVersionResponse crearNuevaVersion(Long idDeposito,
                                                     NuevaVersionDepositoRequest req,
                                                     UUID idUsuario, String direccionIp) {
        throw new EstadoInvalidoException(
            "El versionamiento directo de depósitos fue retirado. Utilice el flujo cuatro ojos MODIFICACION_DEPOSITO en /api/v1/solicitudes-cambio.");
    }

    // ── Consultas ─────────────────────────────────────────────────────────────

    public DepositoResponse buscarPorId(Long idDeposito) {
        return depositoRepository.findById(idDeposito)
            .map(DepositoResponse::from)
            .orElseThrow(() -> new DepositoNotFoundException(idDeposito));
    }

    public DepositoResponse buscarPorNumero(String numeroDeposito) {
        String normalized = numeroDeposito != null ? numeroDeposito.trim() : "";
        if (normalized.isEmpty() || normalized.length() > 50) {
            throw new IllegalArgumentException("El número de depósito debe tener entre 1 y 50 caracteres");
        }
        return depositoRepository.findByNumeroDeposito(normalized)
            .map(DepositoResponse::from)
            .orElseThrow(() -> new DepositoNotFoundException(normalized));
    }

    public DepositoVersionResponse consultarVersionVigente(Long idDeposito) {
        return versionRepository.findVersionVigente(idDeposito)
            .map(DepositoVersionResponse::from)
            .orElseThrow(() -> new DepositoNotFoundException(idDeposito));
    }

    public List<DepositoVersionResponse> consultarTodasVersiones(Long idDeposito) {
        if (!depositoRepository.existsById(idDeposito)) {
            throw new DepositoNotFoundException(idDeposito);
        }
        return versionRepository.findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(idDeposito)
            .stream()
            .map(DepositoVersionResponse::from)
            .collect(Collectors.toList());
    }
}
