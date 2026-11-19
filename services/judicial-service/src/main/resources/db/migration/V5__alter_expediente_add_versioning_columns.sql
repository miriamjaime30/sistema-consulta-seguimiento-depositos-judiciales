-- ═════════════════════════════════════════════════════════════════════════════
-- V5: Incorporación de control de concurrencia optimista (version_control)
--     y versión monotónica de negocio (version_agregado) en tabla expediente.
--
-- Proyecto: Sistema Web de Consulta y Seguimiento de Depósitos Judiciales
-- Microservicio: judicial-service
-- Tarea: TASK-JUD-06-A
--
-- ESPECIFICACIÓN:
--   1. version_control: BIGINT NOT NULL DEFAULT 0 (JPA @Version).
--   2. version_agregado: BIGINT NOT NULL DEFAULT 1 (Dominio / Outbox V2).
--
-- REGLAS DE SEGURIDAD OPERACIONAL:
--   1. Transaccionalidad total: La migración aborta con RAISE EXCEPTION si
--      detecta cualquier incompatibilidad estructural o de catálogo.
--   2. Protección contra bloqueo de catálogo: lock_timeout de 5 segundos
--      para no retener la cola de conexiones si hay transacciones concurrentes.
--   3. Filtrado estricto por CURRENT_SCHEMA y relkind = 'r' (tabla regular).
--   4. Inspección semántica de DEFAULT mediante pg_attribute, pg_attrdef y pg_get_expr.
-- ═════════════════════════════════════════════════════════════════════════════

-- Configurar timeout de bloqueo local para la transacción de migración
SET LOCAL lock_timeout = '5s';

DO $$
DECLARE
    v_schema TEXT;
    v_typname TEXT;
    v_notnull BOOLEAN;
    v_default_expr TEXT;
    v_is_expected BOOLEAN;
BEGIN
    SELECT CURRENT_SCHEMA INTO v_schema;

    -- -------------------------------------------------------------------------
    -- 0. Verificar que 'expediente' exista y sea una tabla regular en el esquema
    -- -------------------------------------------------------------------------
    IF NOT EXISTS (
        SELECT 1 
        FROM pg_class c
        JOIN pg_namespace n ON c.relnamespace = n.oid
        WHERE n.nspname = v_schema
          AND c.relname = 'expediente'
          AND c.relkind = 'r'
    ) THEN
        RAISE EXCEPTION 'La tabla expediente no existe o no es una tabla regular en el esquema objetivo %', v_schema;
    END IF;

    -- -------------------------------------------------------------------------
    -- 1. Validación e incorporación de version_control (JPA @Version)
    -- -------------------------------------------------------------------------
    SELECT 
        t.typname,
        a.attnotnull,
        pg_get_expr(d.adbin, d.adrelid)
    INTO v_typname, v_notnull, v_default_expr
    FROM pg_attribute a
    JOIN pg_class c ON a.attrelid = c.oid
    JOIN pg_namespace n ON c.relnamespace = n.oid
    JOIN pg_type t ON a.atttypid = t.oid
    LEFT JOIN pg_attrdef d ON a.attrelid = d.adrelid AND a.attnum = d.adnum
    WHERE n.nspname = v_schema
      AND c.relname = 'expediente'
      AND c.relkind = 'r'
      AND a.attname = 'version_control'
      AND a.attnum > 0
      AND NOT a.attisdropped;

    IF FOUND THEN
        -- Validar tipo exacto int8 (BIGINT)
        IF v_typname <> 'int8' THEN
            RAISE EXCEPTION 'Incompatibilidad en expediente.version_control: tipo actual %, esperado int8 (BIGINT)', v_typname;
        END IF;

        -- Validar restricción NOT NULL
        IF NOT v_notnull THEN
            RAISE EXCEPTION 'Incompatibilidad en expediente.version_control: la columna permite valores NULL (se requiere NOT NULL)';
        END IF;

        -- Validar que posea DEFAULT
        IF v_default_expr IS NULL THEN
            RAISE EXCEPTION 'Incompatibilidad en expediente.version_control: la columna no posee valor DEFAULT';
        END IF;

        -- Validar semánticamente que el DEFAULT evalúe exactamente a 0
        BEGIN
            EXECUTE 'SELECT (' || v_default_expr || ')::bigint = 0' INTO v_is_expected;
        EXCEPTION WHEN OTHERS THEN
            v_is_expected := FALSE;
        END;

        IF NOT v_is_expected THEN
            RAISE EXCEPTION 'Incompatibilidad en expediente.version_control: valor DEFAULT incompatible: % (se requiere semánticamente 0)', v_default_expr;
        END IF;
    ELSE
        -- Agregar columna con su valor por defecto y restricción NOT NULL
        ALTER TABLE expediente
            ADD COLUMN version_control BIGINT NOT NULL DEFAULT 0;

        COMMENT ON COLUMN expediente.version_control IS
            'Control técnico de concurrencia optimista JPA (@Version). '
            'Gestionado e incrementado automáticamente por Hibernate en cada UPDATE físico.';
    END IF;

    -- -------------------------------------------------------------------------
    -- 2. Validación e incorporación de version_agregado (Negocio / Outbox V2)
    -- -------------------------------------------------------------------------
    SELECT 
        t.typname,
        a.attnotnull,
        pg_get_expr(d.adbin, d.adrelid)
    INTO v_typname, v_notnull, v_default_expr
    FROM pg_attribute a
    JOIN pg_class c ON a.attrelid = c.oid
    JOIN pg_namespace n ON c.relnamespace = n.oid
    JOIN pg_type t ON a.atttypid = t.oid
    LEFT JOIN pg_attrdef d ON a.attrelid = d.adrelid AND a.attnum = d.adnum
    WHERE n.nspname = v_schema
      AND c.relname = 'expediente'
      AND c.relkind = 'r'
      AND a.attname = 'version_agregado'
      AND a.attnum > 0
      AND NOT a.attisdropped;

    IF FOUND THEN
        -- Validar tipo exacto int8 (BIGINT)
        IF v_typname <> 'int8' THEN
            RAISE EXCEPTION 'Incompatibilidad en expediente.version_agregado: tipo actual %, esperado int8 (BIGINT)', v_typname;
        END IF;

        -- Validar restricción NOT NULL
        IF NOT v_notnull THEN
            RAISE EXCEPTION 'Incompatibilidad en expediente.version_agregado: la columna permite valores NULL (se requiere NOT NULL)';
        END IF;

        -- Validar que posea DEFAULT
        IF v_default_expr IS NULL THEN
            RAISE EXCEPTION 'Incompatibilidad en expediente.version_agregado: la columna no posee valor DEFAULT';
        END IF;

        -- Validar semánticamente que el DEFAULT evalúe exactamente a 1
        BEGIN
            EXECUTE 'SELECT (' || v_default_expr || ')::bigint = 1' INTO v_is_expected;
        EXCEPTION WHEN OTHERS THEN
            v_is_expected := FALSE;
        END;

        IF NOT v_is_expected THEN
            RAISE EXCEPTION 'Incompatibilidad en expediente.version_agregado: valor DEFAULT incompatible: % (se requiere semánticamente 1)', v_default_expr;
        END IF;
    ELSE
        -- Agregar columna con su valor por defecto y restricción NOT NULL
        ALTER TABLE expediente
            ADD COLUMN version_agregado BIGINT NOT NULL DEFAULT 1;

        COMMENT ON COLUMN expediente.version_agregado IS
            'Versión monotónica de negocio de la raíz agregada expediente. '
            'Inicia en 1 y se incrementa en +1 por cada mutación sustantiva de negocio. '
            'Se propaga hacia OutboxEvent.aggregateVersion en eventos V2.';
    END IF;
END
$$;
