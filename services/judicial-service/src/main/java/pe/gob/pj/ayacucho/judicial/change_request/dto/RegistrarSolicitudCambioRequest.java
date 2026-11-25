package pe.gob.pj.ayacucho.judicial.change_request.dto;

import jakarta.validation.constraints.*;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;

/**
 * DTO para registrar una solicitud de cambio.
 */
public record RegistrarSolicitudCambioRequest(

    // Obligatorio si es MODIFICACION o ANULACION; null si es ALTA_DEPOSITO o REVOCACION_ASOCIACION
    Long idDeposito,

    // Obligatorio si es ALTA_DEPOSITO; opcional en REVOCACION_ASOCIACION (derivado si se omite)
    Long idExpediente,

    // Obligatorio si es REVOCACION_ASOCIACION
    Long idRelacion,

    @NotNull(message = "El tipo de cambio es obligatorio")
    TipoCambio tipoCambio,

    // JSON con datos actuales (null si es alta)
    String datosAnteriores,

    @NotBlank(message = "Los datos propuestos son obligatorios")
    String datosPropuestos,

    String documentoHashSha256
) {
    public RegistrarSolicitudCambioRequest(
            Long idDeposito, Long idExpediente, TipoCambio tipoCambio,
            String datosAnteriores, String datosPropuestos, String documentoHashSha256) {
        this(idDeposito, idExpediente, null, tipoCambio, datosAnteriores, datosPropuestos, documentoHashSha256);
    }
}
