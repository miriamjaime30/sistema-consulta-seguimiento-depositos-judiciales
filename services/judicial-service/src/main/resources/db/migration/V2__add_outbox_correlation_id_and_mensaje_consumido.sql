-- ═════════════════════════════════════════════════════════════════════════════
-- V2: Incorporación de correlation_id persistente en outbox_event y creación
--     de tabla mensaje_consumido para deduplicación idempotente multi-consumidor
--
-- Proyecto: Sistema Web de Consulta y Seguimiento de Depósitos Judiciales
-- Microservicio: judicial-service
-- Tarea: TASK-JUD-04 (Diseño aprobado en TASK-JUD-04-R2)
-- ═════════════════════════════════════════════════════════════════════════════

-- -----------------------------------------------------------------------------
-- 1. Incorporación de correlation_id persistente en outbox_event
--    Estrictamente aditiva: preserva registros preexistentes asignando UUID v4
-- -----------------------------------------------------------------------------
ALTER TABLE outbox_event
    ADD COLUMN IF NOT EXISTS correlation_id UUID NOT NULL DEFAULT gen_random_uuid();

-- Índice para consultas y trazabilidad distribuida por correlación
CREATE INDEX IF NOT EXISTS idx_outbox_correlation_id
    ON outbox_event (correlation_id);

-- -----------------------------------------------------------------------------
-- 2. Creación de tabla mensaje_consumido para consumo idempotente
--    Clave primaria compuesta (consumidor_id, id_evento) para soportar múltiples
--    consumidores lógicos independientes sobre la misma base de datos.
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS mensaje_consumido (
    consumidor_id       VARCHAR(100)             NOT NULL,
    id_evento           UUID                     NOT NULL,
    tipo_evento         VARCHAR(100)             NOT NULL,
    consumido_en        TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_mensaje_consumido PRIMARY KEY (consumidor_id, id_evento)
);

CREATE INDEX IF NOT EXISTS idx_mensaje_consumido_fecha
    ON mensaje_consumido (consumido_en);

-- -----------------------------------------------------------------------------
-- 3. Concesión de privilegios a judicial_app (si existe el rol)
-- -----------------------------------------------------------------------------
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'judicial_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON mensaje_consumido TO judicial_app;
    END IF;
END
$$;
