package pe.gob.pj.ayacucho.judicial.change_request.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * DTO de solo lectura para exponer cronológicamente las actuaciones de auditoría de una solicitud.
 */
public record SolicitudActuacionResponse(
    Long idActuacion,
    Long idSolicitudCambio,
    UUID idUsuario,
    String accion,
    String tipoActuacion,
    String estadoAnterior,
    String estadoNuevo,
    Integer rondaRevision,
    String motivoObservacion,
    String respuestaSubsanacion,
    String motivoResolucion,
    String documentoHashSha256,
    Instant fechaActuacion
) {
}
