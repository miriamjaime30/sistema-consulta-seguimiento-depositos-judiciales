package pe.gob.pj.ayacucho.reports.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

/**
 * Contrato de payload para eventos de dominio del agregado Expediente (Outbox V2 / ECST).
 * Representa exactamente la estructura emitida por judicial-service para proyecciones analíticas.
 *
 * <p><b>Principio de minimización de datos (Ley N° 29733 de Protección de Datos Personales):</b>
 * Excluye rigurosamente nombres de magistrados (juez), secretarios y datos personales de justiciables.
 *
 * <p><b>Límites Numéricos IEEE-754 / JCS:</b>
 * Defensas de rango del consumidor aplicadas sobre {@code expedienteId} y {@code versionAgregado}:
 * Límite máximo seguro: 9,007,199,254,740,991 (2^53 - 1).
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ExpedienteEventPayload(
    @NotNull(message = "expedienteId no puede ser nulo")
    @Min(value = 1L, message = "expedienteId debe ser >= 1")
    @Max(value = 9007199254740991L, message = "expedienteId excede el límite seguro IEEE-754 (2^53 - 1)")
    Long expedienteId,

    @NotBlank(message = "numeroExpediente no puede estar vacío")
    String numeroExpediente,

    @NotNull(message = "anio no puede ser nulo")
    @Min(value = 1900, message = "anio debe ser >= 1900")
    @Max(value = 2100, message = "anio debe ser <= 2100")
    Integer anio,

    @NotBlank(message = "codigoDistritoJudicial no puede estar vacío")
    String codigoDistritoJudicial,

    @NotBlank(message = "tipoOrgano no puede estar vacío")
    String tipoOrgano,

    @NotBlank(message = "especialidad no puede estar vacía")
    String especialidad,

    @NotBlank(message = "numeroJuzgado no puede estar vacío")
    String numeroJuzgado,

    @NotBlank(message = "estado no puede estar vacío")
    String estado,

    String materia, // Nullable según contrato de dominio

    @NotNull(message = "fechaRegistro no puede ser nula")
    Instant fechaRegistro,

    @NotNull(message = "fechaActualizacion no puede ser nula")
    Instant fechaActualizacion,

    @NotNull(message = "versionAgregado no puede ser nula")
    @Min(value = 1L, message = "versionAgregado debe ser >= 1")
    @Max(value = 9007199254740991L, message = "versionAgregado excede el límite seguro IEEE-754 (2^53 - 1)")
    Long versionAgregado
) {
    public static final long MIN_SAFE_INTEGER = 1L;
    public static final long MAX_SAFE_INTEGER = 9007199254740991L;

    public ExpedienteEventPayload {
        if (expedienteId != null && (expedienteId < MIN_SAFE_INTEGER || expedienteId > MAX_SAFE_INTEGER)) {
            throw new IllegalArgumentException("expedienteId debe estar en el rango seguro [1, 9007199254740991]: " + expedienteId);
        }
        if (versionAgregado != null && (versionAgregado < MIN_SAFE_INTEGER || versionAgregado > MAX_SAFE_INTEGER)) {
            throw new IllegalArgumentException("versionAgregado debe estar en el rango seguro [1, 9007199254740991]: " + versionAgregado);
        }
    }
}
