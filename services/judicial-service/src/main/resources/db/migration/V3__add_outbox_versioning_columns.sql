-- ═════════════════════════════════════════════════════════════════════════════
-- V3: Incorporación de versionado de contratos (event_version) y versionado
--     monotónico de agregados (aggregate_version) en outbox_event.
--
-- Proyecto: Sistema Web de Consulta y Seguimiento de Depósitos Judiciales
-- Microservicio: judicial-service
-- Tarea: TASK-JUD-SHARED-01
--
-- NOTAS CRÍTICAS DE COMPATIBILIDAD:
--   1. Migración estrictamente aditiva: no modifica columnas ni datos existentes.
--   2. event_version = '1.0' para todos los registros históricos preexistentes.
--      Este valor distingue contratos v1 (payload mínimo) de los futuros v2 (ECST).
--   3. aggregate_version = 1 para todos los registros históricos preexistentes.
--      Este valor es un marcador de transición; NO representa una versión de
--      ciclo de vida de negocio verificada. Los consumidores deben discriminar
--      por event_version antes de aplicar guardias monotónicas por aggregate_version.
-- ═════════════════════════════════════════════════════════════════════════════

-- -----------------------------------------------------------------------------
-- 1. Columna de versión de contrato del evento
--    Permite distinguir eventos v1 (payload mínimo, histórico) de v2 (ECST completo).
-- -----------------------------------------------------------------------------
ALTER TABLE outbox_event
    ADD COLUMN IF NOT EXISTS event_version VARCHAR(10) NOT NULL DEFAULT '1.0';

COMMENT ON COLUMN outbox_event.event_version IS
    'Versión del contrato de payload JSON. '
    '''1.0'' = eventos históricos con payload mínimo. '
    '''2.0'' = eventos ECST con estado completo del agregado. '
    'Valor de transición histórico: no garantiza ECST.';

-- -----------------------------------------------------------------------------
-- 2. Columna de versión monotónica del agregado de negocio
--    Permite aplicar guardias de idempotencia en el consumidor.
--    IMPORTANTE: El valor histórico DEFAULT 1 en registros preexistentes NO
--    representa una versión de negocio verificada. Debe discriminarse junto
--    a event_version = '1.0' para evitar guardia monotónica incorrecta.
-- -----------------------------------------------------------------------------
ALTER TABLE outbox_event
    ADD COLUMN IF NOT EXISTS aggregate_version BIGINT NOT NULL DEFAULT 1;

COMMENT ON COLUMN outbox_event.aggregate_version IS
    'Versión monotónica del agregado de negocio en el momento de la mutación. '
    'Valor 1 en eventos históricos (event_version=''1.0'') es de transición, '
    'no representa una versión de ciclo de vida verificada. '
    'Los eventos v2 (event_version=''2.0'') garantizan monotonicidad estricta.';

-- -----------------------------------------------------------------------------
-- 3. Índice compuesto para consultas de drenaje y reconciliación por agregado
--    Soporta: SELECT ... WHERE agregado_tipo = X AND agregado_id = Y
--             ORDER BY aggregate_version ASC
-- -----------------------------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_outbox_agregado_version
    ON outbox_event (agregado_tipo, agregado_id, aggregate_version);

-- -----------------------------------------------------------------------------
-- 4. Índice para identificar y drenar eventos v1 históricos pendientes
--    Soporta: SELECT COUNT(*) FROM outbox_event
--             WHERE event_version = '1.0' AND estado_publicacion IN (...)
-- -----------------------------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_outbox_event_version_estado
    ON outbox_event (event_version, estado_publicacion);

-- -----------------------------------------------------------------------------
-- 5. Concesión de privilegios a judicial_app (si existe el rol)
-- -----------------------------------------------------------------------------
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'judicial_app') THEN
        -- Las columnas nuevas heredan permisos de la tabla; esta sección
        -- es preventiva para futuros re-grants o entornos con permisos granulares.
        GRANT SELECT, INSERT, UPDATE ON outbox_event TO judicial_app;
    END IF;
END
$$;
