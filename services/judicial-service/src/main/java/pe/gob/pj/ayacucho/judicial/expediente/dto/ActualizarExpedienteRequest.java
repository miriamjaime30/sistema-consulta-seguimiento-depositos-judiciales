package pe.gob.pj.ayacucho.judicial.expediente.dto;

import jakarta.validation.constraints.Size;

/**
 * DTO de entrada para la actualización de un expediente judicial existente.
 * Permite actualizar campos de trámite y estado procesal (estado, materia, juez, secretario).
 * Los datos que componen la identificación y radicación del expediente
 * (número, año, código de distrito judicial, tipo de órgano, especialidad, número de juzgado)
 * son inmutables por este caso de uso.
 */
public record ActualizarExpedienteRequest(

    @Size(max = 30, message = "El estado no puede superar 30 caracteres")
    String estado,

    @Size(max = 150, message = "La materia no puede superar 150 caracteres")
    String materia,

    @Size(max = 150, message = "El nombre del juez no puede superar 150 caracteres")
    String juez,

    @Size(max = 150, message = "El nombre del secretario no puede superar 150 caracteres")
    String secretario
) {}
