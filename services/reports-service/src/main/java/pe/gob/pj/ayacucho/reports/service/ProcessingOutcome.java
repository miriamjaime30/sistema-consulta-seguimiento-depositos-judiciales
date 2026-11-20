package pe.gob.pj.ayacucho.reports.service;

/**
 * Resultado clasificado del procesamiento de una trama o evento en el Inbox.
 */
public enum ProcessingOutcome {
    PROCESADO,
    DUPLICADO_EXACTO,
    COLISION_IDENTIDAD,
    COLISION_CAUSAL,
    BLOQUEADO_ACTIVO,
    MAX_INTENTOS_EXCEDIDO,
    ANOMALIA_TERMINAL,
    FALLO_TRANSITORIO
}
