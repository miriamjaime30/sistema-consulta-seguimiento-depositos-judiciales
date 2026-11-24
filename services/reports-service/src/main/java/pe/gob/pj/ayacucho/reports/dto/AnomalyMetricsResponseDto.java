package pe.gob.pj.ayacucho.reports.dto;

/**
 * Resumen cuantitativo agregado para observabilidad administrativa de anomalías.
 */
public record AnomalyMetricsResponseDto(
        Long totalAnomalias,
        Long anomaliasAbiertas,
        Long anomaliasEnAnalisis,
        Long anomaliasResueltas,
        Long anomaliasDescartadas,
        Long anomaliasCriticas,
        Long anomaliasAltas,
        Long anomaliasMedias,
        Long anomaliasBajas
) {
}
