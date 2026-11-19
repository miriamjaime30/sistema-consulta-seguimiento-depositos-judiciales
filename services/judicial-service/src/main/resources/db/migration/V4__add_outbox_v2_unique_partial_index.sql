-- ═════════════════════════════════════════════════════════════════════════════
-- V4: Restricción de unicidad para versiones de agregados v2 en outbox_event
--
-- Proyecto: Sistema Web de Consulta y Seguimiento de Depósitos Judiciales
-- Microservicio: judicial-service
-- Tarea: TASK-JUD-SHARED-02-FIX
--
-- REGLA DE NEGOCIO:
--   Un agregado (agregado_tipo, agregado_id) puede tener como máximo un único
--   evento registrado por cada versión monotónica (aggregate_version) cuando
--   el contrato corresponde a la versión 2 (event_version = '2.0').
--
-- COMPATIBILIDAD CON REGISTROS HISTÓRICOS V1:
--   Los eventos históricos v1 (event_version = '1.0') quedan explícitamente
--   excluidos de la restricción mediante el predicado WHERE event_version = '2.0'.
--   Esto permite la coexistencia legítima de múltiples eventos v1 con el valor
--   de transición aggregate_version = 1 sin violar la unicidad.
-- ═════════════════════════════════════════════════════════════════════════════

-- -----------------------------------------------------------------------------
-- 1. Verificación defensiva previa de datos existentes
--    Garantiza que no existan combinaciones duplicadas v2 antes de crear el índice.
--    Si se detectan duplicados, la migración aborta inmediatamente.
-- -----------------------------------------------------------------------------
DO $$
DECLARE
    duplicados_count INT;
BEGIN
    SELECT COUNT(*)
    INTO duplicados_count
    FROM (
        SELECT agregado_tipo, agregado_id, aggregate_version
        FROM outbox_event
        WHERE event_version = '2.0'
        GROUP BY agregado_tipo, agregado_id, aggregate_version
        HAVING COUNT(*) > 1
    ) sub;

    IF duplicados_count > 0 THEN
        RAISE EXCEPTION 'Abortando migración V4: se detectaron % combinaciones duplicadas de eventos v2 en outbox_event', duplicados_count;
    END IF;
END
$$;

-- -----------------------------------------------------------------------------
-- 2. Validación de estructura en caso de que el índice ya exista
--    Si el índice existe con definición divergente, aborta para no ocultar discrepancias.
-- -----------------------------------------------------------------------------
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM pg_indexes
        WHERE schemaname = 'public'
          AND tablename = 'outbox_event'
          AND indexname = 'uq_outbox_agregado_version_v2'
    ) THEN
        IF NOT EXISTS (
            SELECT 1
            FROM pg_indexes
            WHERE schemaname = 'public'
              AND tablename = 'outbox_event'
              AND indexname = 'uq_outbox_agregado_version_v2'
              AND indexdef LIKE '%UNIQUE INDEX%uq_outbox_agregado_version_v2%agregado_tipo%agregado_id%aggregate_version%WHERE%(event_version = ''2.0''::text)%'
        ) THEN
            RAISE EXCEPTION 'El índice uq_outbox_agregado_version_v2 ya existe pero su definición no coincide con el índice único parcial esperado';
        END IF;
    END IF;
END
$$;

-- -----------------------------------------------------------------------------
-- 3. Creación del índice único parcial para eventos v2
-- -----------------------------------------------------------------------------
CREATE UNIQUE INDEX IF NOT EXISTS uq_outbox_agregado_version_v2
    ON outbox_event (agregado_tipo, agregado_id, aggregate_version)
    WHERE event_version = '2.0';

COMMENT ON INDEX uq_outbox_agregado_version_v2 IS
    'Garantiza unicidad de aggregate_version por agregado exclusivamente para eventos v2 (event_version = ''2.0''). Excluye eventos v1 históricos.';
