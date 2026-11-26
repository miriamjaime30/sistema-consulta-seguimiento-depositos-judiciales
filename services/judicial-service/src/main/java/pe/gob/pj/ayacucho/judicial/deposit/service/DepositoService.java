package pe.gob.pj.ayacucho.judicial.deposit.service;

import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.deposit.domain.*;
import pe.gob.pj.ayacucho.judicial.deposit.dto.*;
import pe.gob.pj.ayacucho.judicial.deposit.repository.*;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionNoActivaException;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.DepositoNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.ExpedienteNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * CU-04: Registro de depósitos judiciales.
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

    // ── CU-04: Registrar Depósito ────────────────────────────────────────────

    /**
     * Registra un nuevo depósito judicial con su primera versión en una sola transacción.
     * Si se indica idBeneficiario, verifica que exista asociación activa con el expediente.
     */
    @Transactional
    public DepositoResponse registrar(RegistrarDepositoRequest req,
                                      UUID idUsuario, String direccionIp) {
        var expediente = expedienteRepository.findById(req.idExpediente())
            .orElseThrow(() -> new ExpedienteNotFoundException(req.idExpediente()));

        // Verificar unicidad de número de depósito
        if (depositoRepository.findByNumeroDeposito(req.numeroDeposito()).isPresent()) {
            throw new DataIntegrityViolationException("Ya existe un depósito con el número: " + req.numeroDeposito());
        }

        var beneficiario = req.idBeneficiario() != null
            ? beneficiarioRepository.findById(req.idBeneficiario())
                .orElseThrow(() -> new BeneficiarioNotFoundException(req.idBeneficiario()))
            : null;

        // Si hay beneficiario, verificar asociación activa con el expediente
        if (beneficiario != null) {
            Instant ahora = Instant.now();
            asociacionRepository.findAsociacionVigenteParaConsulta(
                    req.idExpediente(), req.idBeneficiario(), EstadoAsociacion.ACTIVO, ahora)
                .orElseThrow(() -> new AsociacionNoActivaException(req.idBeneficiario(), req.idExpediente()));
        }

        // 1. Crear depósito judicial
        DepositoJudicial deposito = DepositoJudicial.builder()
            .expediente(expediente)
            .beneficiario(beneficiario)
            .numeroDeposito(req.numeroDeposito().trim())
            .depositante(req.depositante().trim())
            .moneda(req.moneda() != null ? req.moneda() : "PEN")
            .monto(req.monto())
            .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
            .fechaEmision(req.fechaEmision())
            .build();

        DepositoJudicial guardado = depositoRepository.save(deposito);

        // 2. Crear primera versión (es_vigente = TRUE)
        DepositoVersion version = DepositoVersion.builder()
            .deposito(guardado)
            .numeroDeposito(guardado.getNumeroDeposito())
            .depositante(guardado.getDepositante())
            .moneda(guardado.getMoneda())
            .monto(guardado.getMonto())
            .organoJurisdiccional(req.organoJurisdiccional())
            .secretario(req.secretario())
            .demandante(req.demandante())
            .demandado(req.demandado())
            .motivoDeposito(req.motivoDeposito())
            .esVigente(true)
            .build();
        versionRepository.save(version);

        // 3. Registrar en historial (estado inicial)
        HistorialDeposito historial = HistorialDeposito.builder()
            .deposito(guardado)
            .idUsuario(idUsuario)
            .estadoAnterior(null)
            .estadoNuevo(EstadoDeposito.PENDIENTE_PROVEIDO.name())
            .observacion("Registro inicial del depósito")
            .build();
        historialRepository.save(historial);

        // 4. Registrar auditoría
        auditoria.registrar(idUsuario, "DEPOSITO_REGISTRADO", "deposito_judicial",
            String.valueOf(guardado.getIdDeposito()),
            "{\"numero\":\"" + guardado.getNumeroDeposito() + "\",\"monto\":" + guardado.getMonto() + "}",
            direccionIp);

        // 5. Outbox transaccional
        outboxService.registrarEvento(
            "DEPOSITO_REGISTRADO",
            "deposito_judicial",
            String.valueOf(guardado.getIdDeposito()),
            buildPayload(guardado));

        return DepositoResponse.from(guardado);
    }

    // ── CU-05: Nueva Versión ─────────────────────────────────────────────────

    /**
     * Crea una nueva versión inmutable del depósito en una sola transacción:
     * 1. Desactiva versión anterior (TRUE → FALSE, trigger lo valida)
     * 2. Inserta nueva versión con es_vigente = TRUE
     * 3. Registra historial y auditoría
     * 4. Registra evento en outbox
     */
    @Transactional
    public DepositoVersionResponse crearNuevaVersion(Long idDeposito,
                                                     NuevaVersionDepositoRequest req,
                                                     UUID idUsuario, String direccionIp) {
        DepositoJudicial deposito = depositoRepository.findById(idDeposito)
            .orElseThrow(() -> new DepositoNotFoundException(idDeposito));

        if (deposito.getEstadoDeposito().isTerminal()) {
            throw new pe.gob.pj.ayacucho.judicial.shared.exception.EstadoInvalidoException(
                "No se puede versionar un depósito en estado terminal: " + deposito.getEstadoDeposito());
        }

        // 1. Desactivar versión vigente anterior (UPDATE SET es_vigente=FALSE)
        int desactivadas = versionRepository.desactivarVersionesVigentesPrevias(idDeposito);
        if (desactivadas == 0) {
            throw new pe.gob.pj.ayacucho.judicial.shared.exception.EstadoInvalidoException(
                "No existe versión vigente previa para el depósito id=" + idDeposito);
        }

        // 2. Insertar nueva versión (es_vigente = TRUE)
        DepositoVersion nuevaVersion = DepositoVersion.builder()
            .deposito(deposito)
            .numeroDeposito(deposito.getNumeroDeposito())
            .depositante(req.depositante())
            .moneda(req.moneda())
            .monto(req.monto())
            .organoJurisdiccional(req.organoJurisdiccional())
            .secretario(req.secretario())
            .demandante(req.demandante())
            .demandado(req.demandado())
            .motivoDeposito(req.motivoDeposito())
            .esVigente(true)
            .build();
        DepositoVersion versionGuardada = versionRepository.save(nuevaVersion);

        // 3. Historial de versión
        HistorialDeposito historial = HistorialDeposito.builder()
            .deposito(deposito)
            .idUsuario(idUsuario)
            .estadoAnterior(deposito.getEstadoDeposito().name())
            .estadoNuevo(deposito.getEstadoDeposito().name())
            .observacion("Nueva versión registrada: " + req.motivoCambio())
            .build();
        historialRepository.save(historial);

        // 4. Auditoría
        auditoria.registrar(idUsuario, "DEPOSITO_VERSIONADO", "deposito_version",
            String.valueOf(versionGuardada.getIdVersion()),
            "{\"idDeposito\":" + idDeposito + ",\"motivo\":\"" + req.motivoCambio() + "\"}",
            direccionIp);

        // 5. Outbox
        outboxService.registrarEvento(
            "DEPOSITO_VERSIONADO", "deposito_version",
            String.valueOf(versionGuardada.getIdVersion()),
            "{\"idDeposito\":" + idDeposito + "}");

        return DepositoVersionResponse.from(versionGuardada);
    }

    // ── Consultas ─────────────────────────────────────────────────────────────

    public DepositoResponse buscarPorId(Long idDeposito) {
        return depositoRepository.findById(idDeposito)
            .map(DepositoResponse::from)
            .orElseThrow(() -> new DepositoNotFoundException(idDeposito));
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

    // ── Helpers ───────────────────────────────────────────────────────────────

    private String buildPayload(DepositoJudicial d) {
        return "{\"idDeposito\":" + d.getIdDeposito()
            + ",\"numero\":\"" + d.getNumeroDeposito() + "\""
            + ",\"monto\":" + d.getMonto()
            + ",\"moneda\":\"" + d.getMoneda() + "\""
            + ",\"estado\":\"" + d.getEstadoDeposito().name() + "\"}";
    }
}
