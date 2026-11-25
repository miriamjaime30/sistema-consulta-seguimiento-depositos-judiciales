package pe.gob.pj.ayacucho.judicial.change_request.dto;

import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;

import java.time.Instant;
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
    String motivoObservacion
) {
    public SolicitudCambioResponse(
            Long idSolicitudCambio, Long idDeposito, Long idExpediente,
            UUID idUsuarioRegistra, UUID idUsuarioValida, TipoCambio tipoCambio,
            String datosPropuestos, EstadoSolicitud estadoSolicitud,
            Instant fechaRegistro, Instant fechaValidacion, String motivoObservacion) {
        this(idSolicitudCambio, idDeposito, idExpediente, null,
             idUsuarioRegistra, idUsuarioValida, tipoCambio,
             datosPropuestos, estadoSolicitud, fechaRegistro, fechaValidacion, motivoObservacion);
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
            s.getMotivoObservacion()
        );
    }
}
