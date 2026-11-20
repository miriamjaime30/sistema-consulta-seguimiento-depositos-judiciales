-- ====================================================================
-- SCS - Corte Superior de Justicia de Ayacucho
-- Sistema Web de Consulta y Seguimiento de Depósitos Judiciales
-- Microservicio: reports-service
-- Migración Flyway V7: Endurecimiento de Inbox, Sin Routing Key Falsa,
--                      Recuperación de Huérfanos en Proceso y Protección de Estado Terminal en DLQ
-- Base de datos: PostgreSQL 16
-- ====================================================================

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
-- 1. Eliminación del DEFAULT artificial en routing_key (Hallazgo H-01)
-- El transporte debe registrar la routing key real sin asumir un valor por defecto.
-- --------------------------------------------------------------------
ALTER TABLE reports.inbox_recepcion_amqp
    ALTER COLUMN routing_key DROP DEFAULT;

-- --------------------------------------------------------------------
-- 2. Actualización de fn_registrar_recepcion_v6 sin fallback a default (H-01)
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_registrar_recepcion_v6(
    p_received_at TIMESTAMPTZ(6),
    p_event_id_declarado UUID,
    p_raw_message_bytes BYTEA,
    p_raw_payload_sha256 VARCHAR(64),
    p_json_envelope JSONB DEFAULT NULL,
    p_canonical_bytes BYTEA DEFAULT NULL,
    p_canonical_hash VARCHAR(64) DEFAULT NULL,
    p_es_valido_ecst_v2 BOOLEAN DEFAULT FALSE,
    p_routing_key VARCHAR(150) DEFAULT NULL,
    p_message_id VARCHAR(100) DEFAULT NULL
)
RETURNS BIGINT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
DECLARE
    v_id_recepcion BIGINT;
BEGIN
    PERFORM pg_advisory_xact_lock_shared(918273, 1);

    INSERT INTO reports.inbox_recepcion_amqp (
        received_at,
        event_id_declarado,
        raw_message_bytes,
        raw_payload_sha256,
        json_envelope,
        canonical_bytes,
        canonical_hash,
        es_valido_ecst_v2,
        routing_key,
        message_id,
        estado_recepcion
    ) VALUES (
        p_received_at,
        p_event_id_declarado,
        p_raw_message_bytes,
        p_raw_payload_sha256,
        p_json_envelope,
        p_canonical_bytes,
        p_canonical_hash,
        p_es_valido_ecst_v2,
        p_routing_key,
        p_message_id,
        'RECIBIDO'
    ) RETURNING id_recepcion INTO v_id_recepcion;

    RETURN v_id_recepcion;
END;
$$;

-- --------------------------------------------------------------------
-- 3. Actualización de fn_reclamar_recepciones_huerfanas (Hallazgo H-02)
-- Admite recepciones 'RECIBIDO' y 'EN_PROCESO' huérfanas sin fila en deduplicación
-- tras reinicios o caídas abruptas del consumidor AMQP.
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_reclamar_recepciones_huerfanas(
    p_batch_size INTEGER,
    p_antiguedad_segundos INTEGER DEFAULT 30
)
RETURNS TABLE (
    out_id_recepcion BIGINT,
    out_received_at TIMESTAMPTZ(6),
    out_event_id_declarado UUID,
    out_raw_message_bytes BYTEA,
    out_raw_payload_sha256 VARCHAR(64),
    out_canonical_hash VARCHAR(64)
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
DECLARE
    v_now TIMESTAMPTZ(6);
    v_cutoff TIMESTAMPTZ(6);
    r RECORD;
BEGIN
    PERFORM pg_advisory_xact_lock_shared(918273, 1);
    v_now := clock_timestamp();
    v_cutoff := v_now - (GREATEST(p_antiguedad_segundos, 1) || ' seconds')::INTERVAL;

    FOR r IN
        SELECT rx.id_recepcion, rx.received_at, rx.event_id_declarado, rx.raw_message_bytes,
               rx.raw_payload_sha256, rx.canonical_hash
        FROM reports.inbox_recepcion_amqp rx
        WHERE rx.estado_recepcion IN ('RECIBIDO', 'EN_PROCESO')
          AND rx.received_at <= v_cutoff
          AND rx.event_id_declarado IS NOT NULL
          AND NOT EXISTS (
              SELECT 1 FROM reports.inbox_deduplicacion d
              WHERE d.event_id = rx.event_id_declarado
          )
        ORDER BY rx.received_at ASC
        LIMIT GREATEST(p_batch_size, 1)
        FOR UPDATE OF rx SKIP LOCKED
    LOOP
        UPDATE reports.inbox_recepcion_amqp
        SET estado_recepcion = 'EN_PROCESO'
        WHERE id_recepcion = r.id_recepcion AND received_at = r.received_at;

        out_id_recepcion := r.id_recepcion;
        out_received_at := r.received_at;
        out_event_id_declarado := r.event_id_declarado;
        out_raw_message_bytes := r.raw_message_bytes;
        out_raw_payload_sha256 := r.raw_payload_sha256;
        out_canonical_hash := r.canonical_hash;
        RETURN NEXT;
    END LOOP;
    RETURN;
END;
$$;

-- --------------------------------------------------------------------
-- 4. Actualización de fn_registrar_dlq_outbox con Guarda de Estado Terminal (Hallazgo H-03)
-- Impide sobreescribir motivo_error o intentos_fallidos si el registro ya está en
-- estado terminal ('PUBLICADO' o 'FALLIDO').
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_registrar_dlq_outbox(
    p_idempotency_key VARCHAR(128),
    p_event_id UUID,
    p_id_recepcion BIGINT,
    p_exchange_name VARCHAR(150),
    p_routing_key VARCHAR(150),
    p_raw_message_bytes BYTEA,
    p_motivo_error TEXT,
    p_intentos_fallidos INTEGER
)
RETURNS BIGINT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
DECLARE
    v_id_dlq BIGINT;
BEGIN
    PERFORM pg_advisory_xact_lock_shared(918273, 1);

    INSERT INTO reports.inbox_dlq_outbox (
        idempotency_key,
        event_id,
        id_recepcion,
        exchange_name,
        routing_key,
        raw_message_bytes,
        motivo_error,
        intentos_fallidos,
        estado_publicacion,
        creado_en
    ) VALUES (
        p_idempotency_key,
        p_event_id,
        p_id_recepcion,
        p_exchange_name,
        p_routing_key,
        p_raw_message_bytes,
        p_motivo_error,
        p_intentos_fallidos,
        'PENDIENTE',
        clock_timestamp()
    )
    ON CONFLICT (idempotency_key) DO UPDATE
    SET intentos_fallidos = CASE
            WHEN reports.inbox_dlq_outbox.estado_publicacion IN ('PUBLICADO', 'FALLIDO')
            THEN reports.inbox_dlq_outbox.intentos_fallidos
            ELSE EXCLUDED.intentos_fallidos
        END,
        motivo_error = CASE
            WHEN reports.inbox_dlq_outbox.estado_publicacion IN ('PUBLICADO', 'FALLIDO')
            THEN reports.inbox_dlq_outbox.motivo_error
            ELSE EXCLUDED.motivo_error
        END
    RETURNING id_dlq INTO v_id_dlq;

    RETURN v_id_dlq;
END;
$$;

-- --------------------------------------------------------------------
-- 5. Privilegios y Seguridad Mínima Efectiva
-- --------------------------------------------------------------------
ALTER FUNCTION reports.fn_registrar_recepcion_v6(TIMESTAMPTZ(6), UUID, BYTEA, VARCHAR(64), JSONB, BYTEA, VARCHAR(64), BOOLEAN, VARCHAR(150), VARCHAR(100)) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_reclamar_recepciones_huerfanas(INTEGER, INTEGER) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_registrar_dlq_outbox(VARCHAR(128), UUID, BIGINT, VARCHAR(150), VARCHAR(150), BYTEA, TEXT, INTEGER) OWNER TO reports_owner;

REVOKE ALL ON FUNCTION reports.fn_registrar_recepcion_v6(TIMESTAMPTZ(6), UUID, BYTEA, VARCHAR(64), JSONB, BYTEA, VARCHAR(64), BOOLEAN, VARCHAR(150), VARCHAR(100)) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_reclamar_recepciones_huerfanas(INTEGER, INTEGER) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_registrar_dlq_outbox(VARCHAR(128), UUID, BIGINT, VARCHAR(150), VARCHAR(150), BYTEA, TEXT, INTEGER) FROM PUBLIC;

GRANT EXECUTE ON FUNCTION reports.fn_registrar_recepcion_v6(TIMESTAMPTZ(6), UUID, BYTEA, VARCHAR(64), JSONB, BYTEA, VARCHAR(64), BOOLEAN, VARCHAR(150), VARCHAR(100)) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_reclamar_recepciones_huerfanas(INTEGER, INTEGER) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_registrar_dlq_outbox(VARCHAR(128), UUID, BIGINT, VARCHAR(150), VARCHAR(150), BYTEA, TEXT, INTEGER) TO reports_app;

DO $$
BEGIN
    IF CURRENT_USER = 'reports_owner' THEN
        RESET ROLE;
    END IF;
END
$$;
