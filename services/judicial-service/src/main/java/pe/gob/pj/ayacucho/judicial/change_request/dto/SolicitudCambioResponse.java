package pe.gob.pj.ayacucho.judicial.change_request.dto;

import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DTO de respuesta para una solicitud de cambio.
 */
public record SolicitudCambioResponse(
    Long idSolicitudCambio,
    Long idDeposito,
    Long idExpediente,
    Long idRelacion,
    UUID idUsuarioRegistra,
    UUID idUsuarioValida,
    TipoCambio tipoCambio,
    String datosPropuestos,
    EstadoSolicitud estadoSolicitud,
    Instant fechaRegistro,
    Instant fechaValidacion,
    String motivoObservacion,
    UUID idUsuarioObserva,
    Instant fechaObservacion,
    UUID idUsuarioSubsana,
    Instant fechaSubsanacion,
    String respuestaSubsanacion,
    String documentoSubsanacionHashSha256,
    String motivoResolucion,
    Integer rondaRevision,
    List<UUID> validadoresObservadores
) {
    public SolicitudCambioResponse(
            Long idSolicitudCambio, Long idDeposito, Long idExpediente,
            UUID idUsuarioRegistra, UUID idUsuarioValida, TipoCambio tipoCambio,
            String datosPropuestos, EstadoSolicitud estadoSolicitud,
            Instant fechaRegistro, Instant fechaValidacion, String motivoObservacion) {
        this(idSolicitudCambio, idDeposito, idExpediente, null,
             idUsuarioRegistra, idUsuarioValida, tipoCambio,
             datosPropuestos, estadoSolicitud, fechaRegistro, fechaValidacion, motivoObservacion,
             null, null, null, null, null, null, null, 1, List.of());
    }

    public SolicitudCambioResponse(
            Long idSolicitudCambio, Long idDeposito, Long idExpediente, Long idRelacion,
            UUID idUsuarioRegistra, UUID idUsuarioValida, TipoCambio tipoCambio,
            String datosPropuestos, EstadoSolicitud estadoSolicitud,
            Instant fechaRegistro, Instant fechaValidacion, String motivoObservacion) {
        this(idSolicitudCambio, idDeposito, idExpediente, idRelacion,
             idUsuarioRegistra, idUsuarioValida, tipoCambio,
             datosPropuestos, estadoSolicitud, fechaRegistro, fechaValidacion, motivoObservacion,
             null, null, null, null, null, null, null, 1, List.of());
    }

    public static SolicitudCambioResponse from(SolicitudCambio s) {
        return new SolicitudCambioResponse(
            s.getIdSolicitudCambio(),
            s.getDeposito() != null ? s.getDeposito().getIdDeposito() : null,
            s.getExpediente() != null ? s.getExpediente().getIdExpediente() : null,
            s.getBeneficiarioExpediente() != null ? s.getBeneficiarioExpediente().getIdRelacion() : null,
            s.getIdUsuarioRegistra(),
            s.getIdUsuarioValida(),
            s.getTipoCambio(),
            s.getDatosPropuestos(),
            s.getEstadoSolicitud(),
            s.getFechaRegistro(),
            s.getFechaValidacion(),
            s.getMotivoObservacion(),
            s.getIdUsuarioObserva(),
            s.getFechaObservacion(),
            s.getIdUsuarioSubsana(),
            s.getFechaSubsanacion(),
            s.getRespuestaSubsanacion(),
            s.getDocumentoSubsanacionHashSha256(),
            s.getMotivoResolucion(),
            s.getRondaRevision() != null ? s.getRondaRevision() : 1,
            s.obtenerObservadoresUuids()
        );
    }
}
