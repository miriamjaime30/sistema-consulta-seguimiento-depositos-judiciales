package pe.gob.pj.ayacucho.judicial.expediente.dto;

import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;

import java.time.Instant;

/**
 * Contrato de payload para eventos de dominio del agregado Expediente (Outbox V2).
 * Transporta el estado enriquecido y consolidado del expediente (Event-Carried State Transfer).
 *
 * <p><b>Principio de minimización de datos (Ley N° 29733 de Protección de Datos Personales):</b>
 * Excluye rigurosamente datos personales (DNI, nombres de partes/justiciables),
 * nombres de magistrados (juez) o secretarios, credenciales y tokens de seguridad.
 */
public record ExpedienteEventPayload(
    Long expedienteId,
    String numeroExpediente,
    Integer anio,
    String codigoDistritoJudicial,
    String tipoOrgano,
    String especialidad,
    String numeroJuzgado,
    String estado,
    String materia,
    Instant fechaRegistro,
    Instant fechaActualizacion,
    Long versionAgregado
) {
    public static ExpedienteEventPayload from(Expediente e) {
        return new ExpedienteEventPayload(
            e.getIdExpediente(),
            e.getNumeroExpediente(),
            e.getAnio(),
            e.getCodigoDistritoJudicial(),
            e.getTipoOrgano(),
            e.getEspecialidad(),
            e.getNumeroJuzgado(),
            e.getEstado(),
            e.getMateria(),
            e.getCreadoEn(),
            e.getActualizadoEn(),
            e.getVersionAgregado()
        );
    }
}
