package pe.gob.pj.ayacucho.judicial.change_request.service;

import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.exception.*;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * CU-06: Gestión de solicitudes de cambio.
 * CU-07: Separación de responsabilidades (principio cuatro ojos).
 *
 * Regla crítica: idUsuarioValida != idUsuarioRegistra (protegida también por chk_solicitud_cuatro_ojos en PostgreSQL).
 */
@Service
@Transactional(readOnly = true)
public class SolicitudCambioService {

    private final SolicitudCambioRepository solicitudRepository;
    private final DepositoJudicialRepository depositoRepository;
    private final ExpedienteRepository expedienteRepository;
    private final AuditoriaJudicialService auditoria;
    private final OutboxService outboxService;

    public SolicitudCambioService(SolicitudCambioRepository solicitudRepository,
                                  DepositoJudicialRepository depositoRepository,
                                  ExpedienteRepository expedienteRepository,
                                  AuditoriaJudicialService auditoria,
                                  OutboxService outboxService) {
        this.solicitudRepository = solicitudRepository;
        this.depositoRepository = depositoRepository;
        this.expedienteRepository = expedienteRepository;
        this.auditoria = auditoria;
        this.outboxService = outboxService;
    }

    /**
     * CU-06: Registra una nueva solicitud de cambio con estado PENDIENTE.
     * El usuario registrador se extrae siempre del JWT (sub), nunca del request body.
     */
    @Transactional
    public SolicitudCambioResponse registrar(RegistrarSolicitudCambioRequest req,
                                             UUID idUsuarioRegistra, String direccionIp) {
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

        auditoria.registrar(idUsuarioRegistra, "SOLICITUD_REGISTRADA", "solicitud_cambio",
            String.valueOf(guardada.getIdSolicitudCambio()),
            "{\"tipo\":\"" + req.tipoCambio() + "\"}", direccionIp);

        return SolicitudCambioResponse.from(guardada);
    }

    /**
     * CU-07: Aprueba una solicitud (principio cuatro ojos).
     * El validador no puede ser el mismo que registró (AutoaprobacionException).
     */
    @Transactional
    public SolicitudCambioResponse aprobar(Long idSolicitud, UUID idUsuarioValida,
                                           String direccionIp) {
        SolicitudCambio solicitud = buscarSolicitud(idSolicitud);
        validarCuatroOjos(solicitud.getIdUsuarioRegistra(), idUsuarioValida);
        solicitud.resolver(EstadoSolicitud.APROBADA, idUsuarioValida, null);
        SolicitudCambio guardada = solicitudRepository.save(solicitud);

        auditoria.registrar(idUsuarioValida, "SOLICITUD_APROBADA", "solicitud_cambio",
            String.valueOf(idSolicitud), "{}", direccionIp);

        outboxService.registrarEvento("SOLICITUD_APROBADA", "solicitud_cambio",
            String.valueOf(idSolicitud),
            "{\"idSolicitud\":" + idSolicitud + ",\"tipo\":\"" + solicitud.getTipoCambio() + "\"}");

        return SolicitudCambioResponse.from(guardada);
    }

    /**
     * CU-06: Observa la solicitud con motivo obligatorio (vuelve a OBSERVADA para corrección).
     */
    @Transactional
    public SolicitudCambioResponse observar(Long idSolicitud, String motivo,
                                            UUID idUsuarioValida, String direccionIp) {
        if (motivo == null || motivo.isBlank()) {
            throw new IllegalArgumentException("El motivo de observación es obligatorio");
        }
        SolicitudCambio solicitud = buscarSolicitud(idSolicitud);
        validarCuatroOjos(solicitud.getIdUsuarioRegistra(), idUsuarioValida);
        solicitud.resolver(EstadoSolicitud.OBSERVADA, idUsuarioValida, motivo);
        SolicitudCambio guardada = solicitudRepository.save(solicitud);

        auditoria.registrar(idUsuarioValida, "SOLICITUD_OBSERVADA", "solicitud_cambio",
            String.valueOf(idSolicitud),
            "{\"motivo\":\"" + motivo + "\"}", direccionIp);

        return SolicitudCambioResponse.from(guardada);
    }

    /**
     * CU-06: Rechaza la solicitud con motivo obligatorio (estado terminal RECHAZADA).
     */
    @Transactional
    public SolicitudCambioResponse rechazar(Long idSolicitud, String motivo,
                                            UUID idUsuarioValida, String direccionIp) {
        if (motivo == null || motivo.isBlank()) {
            throw new IllegalArgumentException("El motivo de rechazo es obligatorio");
        }
        SolicitudCambio solicitud = buscarSolicitud(idSolicitud);
        validarCuatroOjos(solicitud.getIdUsuarioRegistra(), idUsuarioValida);
        solicitud.resolver(EstadoSolicitud.RECHAZADA, idUsuarioValida, motivo);
        SolicitudCambio guardada = solicitudRepository.save(solicitud);

        auditoria.registrar(idUsuarioValida, "SOLICITUD_RECHAZADA", "solicitud_cambio",
            String.valueOf(idSolicitud),
            "{\"motivo\":\"" + motivo + "\"}", direccionIp);

        return SolicitudCambioResponse.from(guardada);
    }

    /**
     * CU-06: Lista solicitudes pendientes de revisión.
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

    public SolicitudCambioResponse buscarPorId(Long idSolicitud) {
        return SolicitudCambioResponse.from(buscarSolicitud(idSolicitud));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private SolicitudCambio buscarSolicitud(Long idSolicitud) {
        return solicitudRepository.findById(idSolicitud)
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
}
