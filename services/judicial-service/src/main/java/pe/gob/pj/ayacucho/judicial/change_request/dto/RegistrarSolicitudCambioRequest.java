package pe.gob.pj.ayacucho.judicial.change_request.dto;

import jakarta.validation.constraints.*;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;

/**
 * DTO para registrar una solicitud de cambio.
 */
public record RegistrarSolicitudCambioRequest(

    // Obligatorio si es MODIFICACION o ANULACION; null si es ALTA_DEPOSITO
    Long idDeposito,

    // Obligatorio si es ALTA_DEPOSITO
    Long idExpediente,

    @NotNull(message = "El tipo de cambio es obligatorio")
    TipoCambio tipoCambio,

    // JSON con datos actuales (null si es alta)
    String datosAnteriores,

    @NotBlank(message = "Los datos propuestos son obligatorios")
    String datosPropuestos,

    String documentoHashSha256
) {}
