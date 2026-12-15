package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import jakarta.validation.constraints.*;

import java.time.Instant;

/**
 * DTO para crear una asociación entre beneficiario y expediente.
 *
 * <p>TASK-UX-03C (D5): {@code numeroExpedienteVerificado} y {@code dniBeneficiarioVerificado} son OBLIGATORIOS y
 * contienen los identificadores de negocio que el usuario verificó en pantalla. El servicio exige siempre que
 * correspondan a los registros indicados por {@code idExpediente} e {@code idBeneficiario}, de modo que un ID
 * alterado después de la verificación no asocie un registro distinto del confirmado; omitirlos ya no desactiva la
 * verificación. {@code dniBeneficiarioVerificado} es el DNI registrado del beneficiario (8 caracteres en el esquema V13).
 */
public record CrearAsociacionRequest(

    @NotNull(message = "El ID del beneficiario es obligatorio")
    Long idBeneficiario,

    @NotNull(message = "El ID del expediente es obligatorio")
    Long idExpediente,

    @NotBlank(message = "La relación con el expediente es obligatoria")
    @Size(max = 50, message = "La relación no puede superar 50 caracteres")
    String relacionExpediente,

    Instant fechaInicio,

    Instant fechaFin,

    @Size(max = 255, message = "La observación no puede superar 255 caracteres")
    String observacion,

    @NotBlank(message = "El número de expediente verificado es obligatorio")
    @Size(max = 40, message = "El número de expediente verificado no puede superar 40 caracteres")
    String numeroExpedienteVerificado,

    @NotBlank(message = "El DNI verificado del beneficiario es obligatorio")
    @Size(max = 8, message = "El DNI verificado del beneficiario no puede superar 8 caracteres")
    String dniBeneficiarioVerificado
) {
}
