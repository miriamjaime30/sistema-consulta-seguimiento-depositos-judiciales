package pe.gob.pj.ayacucho.judicial.expediente.dto;

import jakarta.validation.constraints.*;

/**
 * DTO de entrada para registrar un nuevo expediente judicial.
 */
public record RegistrarExpedienteRequest(

    @NotBlank(message = "El número de expediente es obligatorio")
    @Size(max = 40, message = "El número de expediente no puede superar 40 caracteres")
    String numeroExpediente,

    @NotNull(message = "El año es obligatorio")
    @Min(value = 2000, message = "El año debe ser mayor o igual a 2000")
    @Max(value = 2100, message = "El año no es válido")
    Integer anio,

    @NotBlank(message = "El código de distrito judicial es obligatorio")
    @Size(max = 10, message = "El código de distrito judicial no puede superar 10 caracteres")
    String codigoDistritoJudicial,

    @NotBlank(message = "El tipo de órgano es obligatorio")
    @Size(max = 5, message = "El tipo de órgano no puede superar 5 caracteres")
    String tipoOrgano,

    @NotBlank(message = "La especialidad es obligatoria")
    @Size(max = 10, message = "La especialidad no puede superar 10 caracteres")
    String especialidad,

    @NotBlank(message = "El número de juzgado es obligatorio")
    @Size(max = 5, message = "El número de juzgado no puede superar 5 caracteres")
    String numeroJuzgado,

    @Size(max = 150, message = "La materia no puede superar 150 caracteres")
    String materia,

    @Size(max = 150, message = "El nombre del juez no puede superar 150 caracteres")
    String juez,

    @Size(max = 150, message = "El nombre del secretario no puede superar 150 caracteres")
    String secretario
) {}
