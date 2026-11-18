package pe.gob.pj.ayacucho.judicial.shared.domain;

/**
 * Estados del ciclo de vida del evento en Transactional Outbox (R11).
 */
public enum EstadoPublicacion {
    PENDIENTE,
    EN_PROCESO,
    PUBLICADO,
    FALLIDO
}
