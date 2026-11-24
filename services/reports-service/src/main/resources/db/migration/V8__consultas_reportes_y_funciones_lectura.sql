-- ====================================================================
-- SCS - Corte Superior de Justicia de Ayacucho
-- Sistema Web de Consulta y Seguimiento de Depósitos Judiciales
-- Microservicio: reports-service
-- Migración Flyway V8: Funciones de Lectura Seguras para Consultas REST y Trazabilidad Causal
-- Base de datos: PostgreSQL 16
-- ====================================================================

-- 1. Verificación obligatoria de contexto de propietario
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_owner') THEN
        RAISE EXCEPTION 'El rol obligatorio reports_owner no existe.'
            USING ERRCODE = '02000';
    END IF;

    IF NOT pg_has_role(CURRENT_USER, 'reports_owner', 'MEMBER') THEN
        RAISE EXCEPTION 'El usuario actual % no es miembro del rol reports_owner.', CURRENT_USER
            USING ERRCODE = '42501';
    END IF;

    EXECUTE 'SET ROLE reports_owner';
END
$$;

-- --------------------------------------------------------------------
-- 1. Función: reports.fn_consultar_timeline_expediente(BIGINT)
-- Retorna el histórico causal de versiones del expediente ordenadas por aggregate_version ASC.
-- Principio de mínimo privilegio: no expone hashes internos, tokens ni bytes AMQP.
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_consultar_timeline_expediente(p_expediente_id BIGINT)
RETURNS TABLE (
    aggregate_version BIGINT,
    numero_expediente VARCHAR(50),
    distrito_judicial VARCHAR(50),
    tipo_organo VARCHAR(50),
    especialidad VARCHAR(50),
    numero_juzgado VARCHAR(50),
    estado VARCHAR(50),
    materia VARCHAR(100),
    fecha_registro TIMESTAMPTZ(6),
    fecha_actualizacion TIMESTAMPTZ(6),
    causal_status VARCHAR(30)
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, reports
AS $$
BEGIN
    IF p_expediente_id IS NULL OR p_expediente_id <= 0 THEN
        RAISE EXCEPTION 'El identificador de expediente debe ser un número positivo mayor a cero'
            USING ERRCODE = '22023'; -- invalid_parameter_value
    END IF;

    RETURN QUERY
    SELECT
        ec.aggregate_version,
        (ec.payload->>'numeroExpediente')::VARCHAR(50) AS numero_expediente,
        (ec.payload->>'codigoDistritoJudicial')::VARCHAR(50) AS distrito_judicial,
        (ec.payload->>'tipoOrgano')::VARCHAR(50) AS tipo_organo,
        (ec.payload->>'especialidad')::VARCHAR(50) AS especialidad,
        (ec.payload->>'numeroJuzgado')::VARCHAR(50) AS numero_juzgado,
        (ec.payload->>'estado')::VARCHAR(50) AS estado,
        (ec.payload->>'materia')::VARCHAR(100) AS materia,
        (ec.payload->>'fechaRegistro')::TIMESTAMPTZ(6) AS fecha_registro,
        (ec.payload->>'fechaActualizacion')::TIMESTAMPTZ(6) AS fecha_actualizacion,
        ec.causal_status
    FROM reports.evento_candidato ec
    WHERE ec.aggregate_type = 'expediente'
      AND ec.aggregate_id = p_expediente_id::text
    ORDER BY ec.aggregate_version ASC;
END;
$$;

ALTER FUNCTION reports.fn_consultar_timeline_expediente(BIGINT) OWNER TO reports_owner;
REVOKE ALL ON FUNCTION reports.fn_consultar_timeline_expediente(BIGINT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION reports.fn_consultar_timeline_expediente(BIGINT) TO reports_app;

-- --------------------------------------------------------------------
-- 2. Función: reports.fn_consultar_resumen_expediente(BIGINT)
-- Retorna el estado más reciente del expediente junto a los indicadores de integridad causal.
-- Evita transferir todo el timeline cuando únicamente se requiere el resumen consolidado.
-- Complejidad: O(k) sobre el rango de versiones del expediente en el índice B-tree de (aggregate_type, aggregate_id, aggregate_version).
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_consultar_resumen_expediente(p_expediente_id BIGINT)
RETURNS TABLE (
    expediente_id BIGINT,
    numero_expediente VARCHAR(50),
    distrito_judicial VARCHAR(50),
    tipo_organo VARCHAR(50),
    especialidad VARCHAR(50),
    numero_juzgado VARCHAR(50),
    estado_actual VARCHAR(50),
    materia VARCHAR(100),
    fecha_registro TIMESTAMPTZ(6),
    fecha_ultima_actualizacion TIMESTAMPTZ(6),
    ultima_version BIGINT,
    total_versiones BIGINT,
    primera_version BIGINT,
    es_historial_completo BOOLEAN,
    tiene_anomalias BOOLEAN
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, reports
AS $$
DECLARE
    v_total BIGINT;
    v_min BIGINT;
    v_max BIGINT;
    v_has_anomalies BOOLEAN;
BEGIN
    IF p_expediente_id IS NULL OR p_expediente_id <= 0 THEN
        RAISE EXCEPTION 'El identificador de expediente debe ser un número positivo mayor a cero'
            USING ERRCODE = '22023'; -- invalid_parameter_value
    END IF;

    -- Cálculo de cobertura causal sobre el agregado
    SELECT
        COUNT(*),
        MIN(aggregate_version),
        MAX(aggregate_version)
    INTO v_total, v_min, v_max
    FROM reports.evento_candidato
    WHERE aggregate_type = 'expediente'
      AND aggregate_id = p_expediente_id::text;

    -- Si no existe historial para el expediente, retorna 0 filas
    IF v_total = 0 OR v_total IS NULL THEN
        RETURN;
    END IF;

    -- Detección de anomalías históricas asociadas al agregado
    SELECT EXISTS (
        SELECT 1
        FROM reports.anomalia_evento
        WHERE aggregate_type = 'expediente'
          AND aggregate_id = p_expediente_id::text
    ) INTO v_has_anomalies;

    RETURN QUERY
    SELECT
        p_expediente_id AS expediente_id,
        (ec.payload->>'numeroExpediente')::VARCHAR(50) AS numero_expediente,
        (ec.payload->>'codigoDistritoJudicial')::VARCHAR(50) AS distrito_judicial,
        (ec.payload->>'tipoOrgano')::VARCHAR(50) AS tipo_organo,
        (ec.payload->>'especialidad')::VARCHAR(50) AS especialidad,
        (ec.payload->>'numeroJuzgado')::VARCHAR(50) AS numero_juzgado,
        (ec.payload->>'estado')::VARCHAR(50) AS estado_actual,
        (ec.payload->>'materia')::VARCHAR(100) AS materia,
        (ec.payload->>'fechaRegistro')::TIMESTAMPTZ(6) AS fecha_registro,
        (ec.payload->>'fechaActualizacion')::TIMESTAMPTZ(6) AS fecha_ultima_actualizacion,
        ec.aggregate_version AS ultima_version,
        v_total AS total_versiones,
        v_min AS primera_version,
        (v_min = 1 AND v_total = v_max) AS es_historial_completo,
        v_has_anomalies AS tiene_anomalias
    FROM reports.evento_candidato ec
    WHERE ec.aggregate_type = 'expediente'
      AND ec.aggregate_id = p_expediente_id::text
      AND ec.aggregate_version = v_max
    LIMIT 1;
END;
$$;

ALTER FUNCTION reports.fn_consultar_resumen_expediente(BIGINT) OWNER TO reports_owner;
REVOKE ALL ON FUNCTION reports.fn_consultar_resumen_expediente(BIGINT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION reports.fn_consultar_resumen_expediente(BIGINT) TO reports_app;

-- --------------------------------------------------------------------
-- 3. Función: reports.fn_consultar_estado_evento(UUID)
-- Diagnóstico administrativo del estado de procesamiento de un evento AMQP.
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_consultar_estado_evento(p_event_id UUID)
RETURNS TABLE (
    event_id UUID,
    estado_inbox VARCHAR(30),
    aggregate_type VARCHAR(50),
    aggregate_id VARCHAR(50),
    aggregate_version BIGINT,
    primer_intento TIMESTAMPTZ(6),
    ultimo_intento TIMESTAMPTZ(6),
    total_intentos INTEGER,
    posee_anomalia BOOLEAN,
    tipo_anomalia VARCHAR(50),
    severidad_anomalia VARCHAR(20)
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, reports
AS $$
BEGIN
    IF p_event_id IS NULL THEN
        RAISE EXCEPTION 'El identificador de evento no puede ser nulo'
            USING ERRCODE = '22023';
    END IF;

    -- 1. Intentar desde inbox_deduplicacion
    RETURN QUERY
    SELECT
        d.event_id,
        d.estado_inbox,
        c.aggregate_type,
        c.aggregate_id,
        c.aggregate_version,
        d.first_received_at AS primer_intento,
        d.leased_at AS ultimo_intento,
        d.intentos AS total_intentos,
        (a.id_anomalia IS NOT NULL) AS posee_anomalia,
        a.tipo_anomalia,
        a.severidad AS severidad_anomalia
    FROM reports.inbox_deduplicacion d
    LEFT JOIN reports.evento_candidato c ON c.event_id = d.event_id
    LEFT JOIN reports.anomalia_evento a ON a.event_id = d.event_id
    WHERE d.event_id = p_event_id;

    IF FOUND THEN
        RETURN;
    END IF;

    -- 2. Fallback si el evento fue descartado tempranamente solo en anomalia_evento
    RETURN QUERY
    SELECT
        a.event_id,
        'ANOMALO'::VARCHAR(30) AS estado_inbox,
        a.aggregate_type,
        a.aggregate_id,
        a.received_version AS aggregate_version,
        a.detectado_en AS primer_intento,
        a.detectado_en AS ultimo_intento,
        a.intentos_observados AS total_intentos,
        TRUE AS posee_anomalia,
        a.tipo_anomalia,
        a.severidad AS severidad_anomalia
    FROM reports.anomalia_evento a
    WHERE a.event_id = p_event_id
    LIMIT 1;

    RETURN;
END;
$$;

ALTER FUNCTION reports.fn_consultar_estado_evento(UUID) OWNER TO reports_owner;
REVOKE ALL ON FUNCTION reports.fn_consultar_estado_evento(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION reports.fn_consultar_estado_evento(UUID) TO reports_app;

-- --------------------------------------------------------------------
-- 4. Función: reports.fn_consultar_metricas_anomalias()
-- Resumen cuantitativo agregado para observabilidad administrativa sin exponer datos sensibles.
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_consultar_metricas_anomalias()
RETURNS TABLE (
    total_anomalias BIGINT,
    anomalias_abiertas BIGINT,
    anomalias_en_analisis BIGINT,
    anomalias_resueltas BIGINT,
    anomalias_descartadas BIGINT,
    anomalias_criticas BIGINT,
    anomalias_altas BIGINT,
    anomalias_medias BIGINT,
    anomalias_bajas BIGINT
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, reports
AS $$
BEGIN
    RETURN QUERY
    SELECT
        COUNT(*) AS total_anomalias,
        COUNT(*) FILTER (WHERE estado_anomalia = 'ABIERTA') AS anomalias_abiertas,
        COUNT(*) FILTER (WHERE estado_anomalia = 'EN_ANALISIS') AS anomalias_en_analisis,
        COUNT(*) FILTER (WHERE estado_anomalia = 'RESUELTA') AS anomalias_resueltas,
        COUNT(*) FILTER (WHERE estado_anomalia = 'DESCARTADA') AS anomalias_descartadas,
        COUNT(*) FILTER (WHERE severidad = 'CRITICA') AS anomalias_criticas,
        COUNT(*) FILTER (WHERE severidad = 'ALTA') AS anomalias_altas,
        COUNT(*) FILTER (WHERE severidad = 'MEDIA') AS anomalias_medias,
        COUNT(*) FILTER (WHERE severidad = 'BAJA') AS anomalias_bajas
    FROM reports.anomalia_evento;
END;
$$;

ALTER FUNCTION reports.fn_consultar_metricas_anomalias() OWNER TO reports_owner;
REVOKE ALL ON FUNCTION reports.fn_consultar_metricas_anomalias() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION reports.fn_consultar_metricas_anomalias() TO reports_app;

-- 5. Restauración del rol de sesión si corresponde
DO $$
BEGIN
    IF CURRENT_USER = 'reports_owner' THEN
        RESET ROLE;
    END IF;
END
$$;
