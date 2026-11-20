-- ====================================================================
-- SCS - Corte Superior de Justicia de Ayacucho
-- Sistema Web de Consulta y Seguimiento de Depósitos Judiciales
-- Microservicio: reports-service
-- Migración Flyway V6: Recuperación Durable del Inbox, Full Jitter, Fencing y DLQ Outbox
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
-- 1. Extensión de inbox_recepcion_amqp para Trazabilidad y Recuperación
-- --------------------------------------------------------------------
ALTER TABLE reports.inbox_recepcion_amqp
    ADD COLUMN IF NOT EXISTS routing_key VARCHAR(150) NULL DEFAULT 'judicial.expediente.registrado';

ALTER TABLE reports.inbox_recepcion_amqp
    ADD COLUMN IF NOT EXISTS message_id VARCHAR(100) NULL;

ALTER TABLE reports.inbox_recepcion_amqp
    ADD COLUMN IF NOT EXISTS estado_recepcion VARCHAR(30) NOT NULL DEFAULT 'RECIBIDO';

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_inbox_recepcion_estado'
    ) THEN
        ALTER TABLE reports.inbox_recepcion_amqp
            ADD CONSTRAINT chk_inbox_recepcion_estado CHECK (
                estado_recepcion IN ('RECIBIDO', 'EN_PROCESO', 'PROCESADO', 'ANOMALO', 'DESCARTADO')
            );
    END IF;
END
$$;

CREATE INDEX IF NOT EXISTS idx_inbox_recepcion_huerfanos
    ON reports.inbox_recepcion_amqp (estado_recepcion, received_at)
    WHERE estado_recepcion = 'RECIBIDO';

-- --------------------------------------------------------------------
-- 2. Extensión de inbox_deduplicacion para Programación de Reintentos
-- --------------------------------------------------------------------
ALTER TABLE reports.inbox_deduplicacion
    ADD COLUMN IF NOT EXISTS proximo_intento_en TIMESTAMPTZ(6) NULL DEFAULT NULL;

ALTER TABLE reports.inbox_deduplicacion
    ADD COLUMN IF NOT EXISTS motivo_ultimo_fallo TEXT NULL DEFAULT NULL;

ALTER TABLE reports.inbox_deduplicacion
    ADD COLUMN IF NOT EXISTS worker_id VARCHAR(100) NULL DEFAULT NULL;

CREATE INDEX IF NOT EXISTS idx_inbox_dedup_proximo_intento
    ON reports.inbox_deduplicacion (estado_inbox, proximo_intento_en)
    WHERE estado_inbox IN ('RESERVADO', 'EN_PROCESO');

-- --------------------------------------------------------------------
-- 3. Tabla de Publicación Terminal a DLQ (Outbox Pattern para DLQ)
-- Asegura que eventos que agotaron 5 reintentos tras haber sido confirmados
-- con ACK en RabbitMQ puedan publicarse durablemente a la DLQ sin perder evidencia.
-- --------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS reports.inbox_dlq_outbox (
    id_dlq                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    idempotency_key         VARCHAR(128) NOT NULL UNIQUE,
    event_id                UUID NULL,
    id_recepcion            BIGINT NOT NULL,
    exchange_name           VARCHAR(150) NOT NULL,
    routing_key             VARCHAR(150) NOT NULL,
    raw_message_bytes       BYTEA NOT NULL,
    motivo_error            TEXT NOT NULL,
    intentos_fallidos       INTEGER NOT NULL,
    estado_publicacion      VARCHAR(30) NOT NULL DEFAULT 'PENDIENTE',
    reintentos_publicacion  INTEGER NOT NULL DEFAULT 0,
    token_lease             UUID NULL,
    bloqueado_hasta         TIMESTAMPTZ(6) NULL,
    reservado_por           VARCHAR(100) NULL,
    creado_en               TIMESTAMPTZ(6) NOT NULL DEFAULT clock_timestamp(),
    publicado_en            TIMESTAMPTZ(6) NULL,
    ultimo_error_pub        TEXT NULL,

    CONSTRAINT chk_dlq_outbox_intentos CHECK (intentos_fallidos >= 1),
    CONSTRAINT chk_dlq_outbox_reintentos_pub CHECK (reintentos_publicacion >= 0),
    CONSTRAINT chk_dlq_outbox_estado CHECK (
        estado_publicacion IN ('PENDIENTE', 'RESERVADO', 'PUBLICADO', 'FALLIDO')
    )
);

CREATE INDEX IF NOT EXISTS idx_inbox_dlq_outbox_pendientes
    ON reports.inbox_dlq_outbox (estado_publicacion, creado_en)
    WHERE estado_publicacion IN ('PENDIENTE', 'RESERVADO');

-- --------------------------------------------------------------------
-- 4. Funciones Seguras V6
-- --------------------------------------------------------------------

-- 4.1 Registro de Recepción V6 con Metadatos de Transporte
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
        COALESCE(p_routing_key, 'judicial.expediente.registrado'),
        p_message_id,
        'RECIBIDO'
    ) RETURNING id_recepcion INTO v_id_recepcion;

    RETURN v_id_recepcion;
END;
$$;

-- 4.2 Actualización de Estado de Recepción
CREATE OR REPLACE FUNCTION reports.fn_actualizar_estado_recepcion(
    p_id_recepcion BIGINT,
    p_nuevo_estado VARCHAR(30)
)
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
BEGIN
    PERFORM pg_advisory_xact_lock_shared(918273, 1);

    UPDATE reports.inbox_recepcion_amqp
    SET estado_recepcion = p_nuevo_estado
    WHERE id_recepcion = p_id_recepcion;

    RETURN FOUND;
END;
$$;

-- 4.3 Registro de Fallo Transitorio y Programación de Reintento
CREATE OR REPLACE FUNCTION reports.fn_registrar_fallo_transitorio_inbox(
    p_event_id UUID,
    p_lease_token UUID,
    p_fence_version BIGINT,
    p_proximo_intento TIMESTAMPTZ(6),
    p_motivo_error TEXT
)
RETURNS TABLE (
    out_resultado VARCHAR(30),
    out_intentos INTEGER,
    out_estado_inbox VARCHAR(30)
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
DECLARE
    v_rec RECORD;
    v_now TIMESTAMPTZ(6);
BEGIN
    PERFORM pg_advisory_xact_lock_shared(918273, 1);
    v_now := clock_timestamp();

    SELECT * INTO v_rec
    FROM reports.inbox_deduplicacion
    WHERE event_id = p_event_id
    FOR UPDATE;

    IF NOT FOUND THEN
        RETURN QUERY SELECT 'EVENTO_NO_ENCONTRADO'::VARCHAR(30), 0, 'INEXISTENTE'::VARCHAR(30);
        RETURN;
    END IF;

    IF v_rec.lease_token <> p_lease_token OR v_rec.fence_version <> p_fence_version THEN
        RETURN QUERY SELECT 'FENCE_CONFLICT'::VARCHAR(30), v_rec.intentos, v_rec.estado_inbox;
        RETURN;
    END IF;

    IF v_rec.intentos >= 5 THEN
        UPDATE reports.inbox_deduplicacion
        SET estado_inbox = 'ANOMALO',
            motivo_ultimo_fallo = p_motivo_error,
            processed_at = v_now,
            worker_id = NULL
        WHERE event_id = p_event_id;

        RETURN QUERY SELECT 'MAX_INTENTOS_EXCEDIDO'::VARCHAR(30), v_rec.intentos, 'ANOMALO'::VARCHAR(30);
        RETURN;
    END IF;

    UPDATE reports.inbox_deduplicacion
    SET proximo_intento_en = p_proximo_intento,
        motivo_ultimo_fallo = p_motivo_error,
        lease_expires_at = v_now,
        worker_id = NULL
    WHERE event_id = p_event_id;

    RETURN QUERY SELECT 'REINTENTO_PROGRAMADO'::VARCHAR(30), v_rec.intentos, v_rec.estado_inbox;
    RETURN;
END;
$$;

-- 4.4 Reclamación Atómica de Lotes de Inbox Pendientes (FOR UPDATE SKIP LOCKED)
CREATE OR REPLACE FUNCTION reports.fn_reclamar_inbox_pendientes(
    p_batch_size INTEGER,
    p_lease_duration_seconds INTEGER,
    p_worker_id VARCHAR(100)
)
RETURNS TABLE (
    out_event_id UUID,
    out_id_recepcion BIGINT,
    out_raw_message_bytes BYTEA,
    out_canonical_hash VARCHAR(64),
    out_lease_token UUID,
    out_fence_version BIGINT,
    out_intentos INTEGER,
    out_proximo_intento_en TIMESTAMPTZ(6)
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
DECLARE
    v_now TIMESTAMPTZ(6);
    v_new_expires TIMESTAMPTZ(6);
    r RECORD;
    v_token UUID;
    v_fence BIGINT;
BEGIN
    PERFORM pg_advisory_xact_lock_shared(918273, 1);
    v_now := clock_timestamp();
    v_new_expires := v_now + (GREATEST(p_lease_duration_seconds, 10) || ' seconds')::INTERVAL;

    FOR r IN
        SELECT d.event_id, d.id_recepcion, d.canonical_hash, d.fence_version, d.intentos,
               d.proximo_intento_en, rx.raw_message_bytes
        FROM reports.inbox_deduplicacion d
        JOIN reports.inbox_recepcion_amqp rx ON d.id_recepcion = rx.id_recepcion
        WHERE d.estado_inbox IN ('RESERVADO', 'EN_PROCESO')
          AND (d.proximo_intento_en IS NULL OR d.proximo_intento_en <= v_now)
          AND (d.lease_expires_at <= v_now OR d.worker_id IS NULL)
          AND d.intentos < 5
        ORDER BY d.proximo_intento_en NULLS FIRST, d.received_at ASC
        LIMIT GREATEST(p_batch_size, 1)
        FOR UPDATE OF d SKIP LOCKED
    LOOP
        v_token := gen_random_uuid();
        v_fence := r.fence_version + 1;

        UPDATE reports.inbox_deduplicacion
        SET lease_token = v_token,
            fence_version = v_fence,
            intentos = r.intentos + 1,
            leased_at = v_now,
            lease_expires_at = v_new_expires,
            worker_id = p_worker_id
        WHERE event_id = r.event_id;

        out_event_id := r.event_id;
        out_id_recepcion := r.id_recepcion;
        out_raw_message_bytes := r.raw_message_bytes;
        out_canonical_hash := r.canonical_hash;
        out_lease_token := v_token;
        out_fence_version := v_fence;
        out_intentos := r.intentos + 1;
        out_proximo_intento_en := r.proximo_intento_en;
        RETURN NEXT;
    END LOOP;
    RETURN;
END;
$$;

-- 4.5 Reclamación de Recepciones Huérfanas (Sin Fila de Deduplicación)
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
        WHERE rx.estado_recepcion = 'RECIBIDO'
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

-- 4.6 Registro Durable en DLQ Outbox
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
    SET intentos_fallidos = EXCLUDED.intentos_fallidos,
        motivo_error = EXCLUDED.motivo_error
    RETURNING id_dlq INTO v_id_dlq;

    RETURN v_id_dlq;
END;
$$;

-- 4.7 Reclamación de Lotes de DLQ Outbox
CREATE OR REPLACE FUNCTION reports.fn_reclamar_dlq_outbox(
    p_batch_size INTEGER,
    p_lease_seconds INTEGER,
    p_worker_id VARCHAR(100)
)
RETURNS TABLE (
    out_id_dlq BIGINT,
    out_idempotency_key VARCHAR(128),
    out_event_id UUID,
    out_exchange_name VARCHAR(150),
    out_routing_key VARCHAR(150),
    out_raw_message_bytes BYTEA,
    out_token_lease UUID
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
DECLARE
    v_now TIMESTAMPTZ(6);
    v_expires TIMESTAMPTZ(6);
    r RECORD;
    v_token UUID;
BEGIN
    PERFORM pg_advisory_xact_lock_shared(918273, 1);
    v_now := clock_timestamp();
    v_expires := v_now + (GREATEST(p_lease_seconds, 10) || ' seconds')::INTERVAL;

    FOR r IN
        SELECT id_dlq, idempotency_key, event_id, exchange_name, routing_key, raw_message_bytes
        FROM reports.inbox_dlq_outbox
        WHERE estado_publicacion IN ('PENDIENTE', 'RESERVADO')
          AND (bloqueado_hasta IS NULL OR bloqueado_hasta <= v_now)
        ORDER BY creado_en ASC
        LIMIT GREATEST(p_batch_size, 1)
        FOR UPDATE SKIP LOCKED
    LOOP
        v_token := gen_random_uuid();
        UPDATE reports.inbox_dlq_outbox
        SET estado_publicacion = 'RESERVADO',
            token_lease = v_token,
            bloqueado_hasta = v_expires,
            reservado_por = p_worker_id
        WHERE id_dlq = r.id_dlq;

        out_id_dlq := r.id_dlq;
        out_idempotency_key := r.idempotency_key;
        out_event_id := r.event_id;
        out_exchange_name := r.exchange_name;
        out_routing_key := r.routing_key;
        out_raw_message_bytes := r.raw_message_bytes;
        out_token_lease := v_token;
        RETURN NEXT;
    END LOOP;
    RETURN;
END;
$$;

-- 4.8 Confirmación de Publicación Exitosa en DLQ
CREATE OR REPLACE FUNCTION reports.fn_confirmar_publicacion_dlq(
    p_id_dlq BIGINT,
    p_token_lease UUID
)
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
DECLARE
    v_rec RECORD;
BEGIN
    PERFORM pg_advisory_xact_lock_shared(918273, 1);

    SELECT * INTO v_rec
    FROM reports.inbox_dlq_outbox
    WHERE id_dlq = p_id_dlq
    FOR UPDATE;

    IF NOT FOUND THEN
        RETURN FALSE;
    END IF;

    IF v_rec.token_lease <> p_token_lease THEN
        RETURN FALSE;
    END IF;

    UPDATE reports.inbox_dlq_outbox
    SET estado_publicacion = 'PUBLICADO',
        publicado_en = clock_timestamp(),
        token_lease = NULL,
        bloqueado_hasta = NULL
    WHERE id_dlq = p_id_dlq;

    RETURN TRUE;
END;
$$;

-- 4.9 Registro de Fallo en Publicación DLQ
CREATE OR REPLACE FUNCTION reports.fn_fallar_publicacion_dlq(
    p_id_dlq BIGINT,
    p_token_lease UUID,
    p_error TEXT
)
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
DECLARE
    v_rec RECORD;
BEGIN
    PERFORM pg_advisory_xact_lock_shared(918273, 1);

    SELECT * INTO v_rec
    FROM reports.inbox_dlq_outbox
    WHERE id_dlq = p_id_dlq
    FOR UPDATE;

    IF NOT FOUND THEN
        RETURN FALSE;
    END IF;

    IF v_rec.token_lease <> p_token_lease THEN
        RETURN FALSE;
    END IF;

    UPDATE reports.inbox_dlq_outbox
    SET reintentos_publicacion = reintentos_publicacion + 1,
        ultimo_error_pub = p_error,
        token_lease = NULL,
        bloqueado_hasta = NULL,
        reservado_por = NULL,
        estado_publicacion = CASE WHEN reintentos_publicacion + 1 >= 5 THEN 'FALLIDO' ELSE 'PENDIENTE' END
    WHERE id_dlq = p_id_dlq;

    RETURN TRUE;
END;
$$;

-- --------------------------------------------------------------------
-- 5. Privilegios y Seguridad Mínima Efectiva
-- --------------------------------------------------------------------
ALTER TABLE reports.inbox_dlq_outbox OWNER TO reports_owner;
REVOKE ALL ON TABLE reports.inbox_dlq_outbox FROM PUBLIC;

ALTER FUNCTION reports.fn_registrar_recepcion_v6(TIMESTAMPTZ(6), UUID, BYTEA, VARCHAR(64), JSONB, BYTEA, VARCHAR(64), BOOLEAN, VARCHAR(150), VARCHAR(100)) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_actualizar_estado_recepcion(BIGINT, VARCHAR(30)) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_registrar_fallo_transitorio_inbox(UUID, UUID, BIGINT, TIMESTAMPTZ(6), TEXT) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_reclamar_inbox_pendientes(INTEGER, INTEGER, VARCHAR(100)) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_reclamar_recepciones_huerfanas(INTEGER, INTEGER) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_registrar_dlq_outbox(VARCHAR(128), UUID, BIGINT, VARCHAR(150), VARCHAR(150), BYTEA, TEXT, INTEGER) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_reclamar_dlq_outbox(INTEGER, INTEGER, VARCHAR(100)) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_confirmar_publicacion_dlq(BIGINT, UUID) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_fallar_publicacion_dlq(BIGINT, UUID, TEXT) OWNER TO reports_owner;

REVOKE ALL ON FUNCTION reports.fn_registrar_recepcion_v6(TIMESTAMPTZ(6), UUID, BYTEA, VARCHAR(64), JSONB, BYTEA, VARCHAR(64), BOOLEAN, VARCHAR(150), VARCHAR(100)) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_actualizar_estado_recepcion(BIGINT, VARCHAR(30)) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_registrar_fallo_transitorio_inbox(UUID, UUID, BIGINT, TIMESTAMPTZ(6), TEXT) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_reclamar_inbox_pendientes(INTEGER, INTEGER, VARCHAR(100)) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_reclamar_recepciones_huerfanas(INTEGER, INTEGER) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_registrar_dlq_outbox(VARCHAR(128), UUID, BIGINT, VARCHAR(150), VARCHAR(150), BYTEA, TEXT, INTEGER) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_reclamar_dlq_outbox(INTEGER, INTEGER, VARCHAR(100)) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_confirmar_publicacion_dlq(BIGINT, UUID) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_fallar_publicacion_dlq(BIGINT, UUID, TEXT) FROM PUBLIC;

GRANT EXECUTE ON FUNCTION reports.fn_registrar_recepcion_v6(TIMESTAMPTZ(6), UUID, BYTEA, VARCHAR(64), JSONB, BYTEA, VARCHAR(64), BOOLEAN, VARCHAR(150), VARCHAR(100)) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_actualizar_estado_recepcion(BIGINT, VARCHAR(30)) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_registrar_fallo_transitorio_inbox(UUID, UUID, BIGINT, TIMESTAMPTZ(6), TEXT) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_reclamar_inbox_pendientes(INTEGER, INTEGER, VARCHAR(100)) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_reclamar_recepciones_huerfanas(INTEGER, INTEGER) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_registrar_dlq_outbox(VARCHAR(128), UUID, BIGINT, VARCHAR(150), VARCHAR(150), BYTEA, TEXT, INTEGER) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_reclamar_dlq_outbox(INTEGER, INTEGER, VARCHAR(100)) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_confirmar_publicacion_dlq(BIGINT, UUID) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_fallar_publicacion_dlq(BIGINT, UUID, TEXT) TO reports_app;

DO $$
BEGIN
    IF CURRENT_USER = 'reports_owner' THEN
        RESET ROLE;
    END IF;
END
$$;
