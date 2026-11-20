-- ====================================================================
-- SCS - Corte Superior de Justicia de Ayacucho
-- Sistema Web de Consulta y Seguimiento de Depósitos Judiciales
-- Microservicio: reports-service
-- Migración Flyway V5: Fencing, Leases, Funciones Seguras y Locks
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
-- 2. Extensión de inbox_deduplicacion para control de leases y reintentos
-- --------------------------------------------------------------------
ALTER TABLE reports.inbox_deduplicacion
    ADD COLUMN IF NOT EXISTS lease_expires_at TIMESTAMPTZ(6) NOT NULL DEFAULT (clock_timestamp() + interval '60 seconds');

ALTER TABLE reports.inbox_deduplicacion
    ADD COLUMN IF NOT EXISTS intentos INTEGER NOT NULL DEFAULT 1;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_inbox_dedup_intentos'
    ) THEN
        ALTER TABLE reports.inbox_deduplicacion
            ADD CONSTRAINT chk_inbox_dedup_intentos CHECK (intentos >= 1 AND intentos <= 5);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_inbox_dedup_lease_expiry'
    ) THEN
        ALTER TABLE reports.inbox_deduplicacion
            ADD CONSTRAINT chk_inbox_dedup_lease_expiry CHECK (lease_expires_at >= leased_at);
    END IF;
END
$$;

CREATE INDEX IF NOT EXISTS idx_inbox_dedup_lease_exp
    ON reports.inbox_deduplicacion (estado_inbox, lease_expires_at);

-- --------------------------------------------------------------------
-- 3. Protocolo de Advisory Locks Transaccionales
-- L1 Compartido para escritores: pg_advisory_xact_lock_shared(918273, 1)
-- L1 Exclusivo para operaciones globales: pg_advisory_xact_lock(918273, 1)
-- L2 Corte de proyecciones / generación: pg_advisory_xact_lock(918273, 2)
-- Orden obligatorio de adquisición: L1 antes de L2
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_adquirir_lock_escritor_compartido()
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
BEGIN
    PERFORM pg_advisory_xact_lock_shared(918273, 1);
END;
$$;

CREATE OR REPLACE FUNCTION reports.fn_adquirir_lock_exclusivo_global()
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
BEGIN
    PERFORM pg_advisory_xact_lock(918273, 1);
END;
$$;

CREATE OR REPLACE FUNCTION reports.fn_adquirir_lock_corte()
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
BEGIN
    PERFORM pg_advisory_xact_lock(918273, 2);
END;
$$;

-- --------------------------------------------------------------------
-- 4. Registro de Recepción AMQP (Función Segura con Lock L1)
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_registrar_recepcion(
    p_received_at TIMESTAMPTZ(6),
    p_event_id_declarado UUID,
    p_raw_message_bytes BYTEA,
    p_raw_payload_sha256 VARCHAR(64),
    p_json_envelope JSONB DEFAULT NULL,
    p_canonical_bytes BYTEA DEFAULT NULL,
    p_canonical_hash VARCHAR(64) DEFAULT NULL,
    p_es_valido_ecst_v2 BOOLEAN DEFAULT FALSE
)
RETURNS BIGINT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
DECLARE
    v_id_recepcion BIGINT;
BEGIN
    -- Protocolo: Escritores coordinados deben adquirir lock L1 compartido
    PERFORM pg_advisory_xact_lock_shared(918273, 1);

    INSERT INTO reports.inbox_recepcion_amqp (
        received_at,
        event_id_declarado,
        raw_message_bytes,
        raw_payload_sha256,
        json_envelope,
        canonical_bytes,
        canonical_hash,
        es_valido_ecst_v2
    ) VALUES (
        p_received_at,
        p_event_id_declarado,
        p_raw_message_bytes,
        p_raw_payload_sha256,
        p_json_envelope,
        p_canonical_bytes,
        p_canonical_hash,
        p_es_valido_ecst_v2
    ) RETURNING id_recepcion INTO v_id_recepcion;

    RETURN v_id_recepcion;
END;
$$;

-- --------------------------------------------------------------------
-- 5. Adquisición y Recuperación Atómica de Leases con Fencing
-- Semántica de límite temporal:
--   Una reserva se considera recuperable cuando ha transcurrido más
--   de 30 segundos desde su vencimiento establecido (lease_expires_at).
-- Política de reintentos: 5 intentos totales (1 inicial + 4 reintentos).
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_adquirir_lease(
    p_event_id UUID,
    p_id_recepcion BIGINT,
    p_received_at TIMESTAMPTZ(6),
    p_canonical_hash VARCHAR(64),
    p_lease_duration_seconds INTEGER DEFAULT 60
)
RETURNS TABLE (
    out_resultado VARCHAR(30),
    out_lease_token UUID,
    out_fence_version BIGINT,
    out_estado_inbox VARCHAR(30),
    out_intentos INTEGER,
    out_leased_at TIMESTAMPTZ(6),
    out_lease_expires_at TIMESTAMPTZ(6)
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
DECLARE
    v_rec RECORD;
    v_new_token UUID;
    v_new_fence BIGINT;
    v_new_expires TIMESTAMPTZ(6);
    v_now TIMESTAMPTZ(6);
BEGIN
    -- L1: lock compartido de escritores
    PERFORM pg_advisory_xact_lock_shared(918273, 1);

    v_now := clock_timestamp();
    v_new_expires := v_now + (GREATEST(p_lease_duration_seconds, 10) || ' seconds')::INTERVAL;

    -- Bloqueo de fila para evitar condiciones de carrera concurrentes
    SELECT * INTO v_rec
    FROM reports.inbox_deduplicacion
    WHERE event_id = p_event_id
    FOR UPDATE;

    IF NOT FOUND THEN
        -- Adquisición inicial: evento nuevo
        v_new_token := gen_random_uuid();
        v_new_fence := 1;

        INSERT INTO reports.inbox_deduplicacion (
            event_id,
            id_recepcion,
            received_at,
            canonical_hash,
            estado_inbox,
            lease_token,
            fence_version,
            leased_at,
            lease_expires_at,
            intentos,
            first_received_at
        ) VALUES (
            p_event_id,
            p_id_recepcion,
            p_received_at,
            p_canonical_hash,
            'RESERVADO',
            v_new_token,
            v_new_fence,
            v_now,
            v_new_expires,
            1,
            p_received_at
        );

        RETURN QUERY SELECT
            'ADQUIRIDO'::VARCHAR(30),
            v_new_token,
            v_new_fence,
            'RESERVADO'::VARCHAR(30),
            1,
            v_now,
            v_new_expires;
        RETURN;
    END IF;

    -- Evento ya registrado en deduplicación
    -- Caso 1: Evento procesado o descartado
    IF v_rec.estado_inbox IN ('PROCESADO', 'DESCARTADO') THEN
        IF v_rec.canonical_hash IS NOT NULL AND p_canonical_hash IS NOT NULL AND v_rec.canonical_hash <> p_canonical_hash THEN
            RETURN QUERY SELECT
                'COLISION_IDENTIDAD'::VARCHAR(30),
                v_rec.lease_token,
                v_rec.fence_version,
                v_rec.estado_inbox,
                v_rec.intentos,
                v_rec.leased_at,
                v_rec.lease_expires_at;
            RETURN;
        END IF;

        RETURN QUERY SELECT
            'DUPLICADO_EXACTO'::VARCHAR(30),
            v_rec.lease_token,
            v_rec.fence_version,
            v_rec.estado_inbox,
            v_rec.intentos,
            v_rec.leased_at,
            v_rec.lease_expires_at;
        RETURN;
    END IF;

    -- Caso 2: Evento en estado anómalo
    IF v_rec.estado_inbox = 'ANOMALO' THEN
        IF v_rec.canonical_hash IS NOT NULL AND p_canonical_hash IS NOT NULL AND v_rec.canonical_hash <> p_canonical_hash THEN
            RETURN QUERY SELECT
                'COLISION_IDENTIDAD'::VARCHAR(30),
                v_rec.lease_token,
                v_rec.fence_version,
                v_rec.estado_inbox,
                v_rec.intentos,
                v_rec.leased_at,
                v_rec.lease_expires_at;
            RETURN;
        END IF;

        RETURN QUERY SELECT
            'BLOQUEADO_ANOMALO'::VARCHAR(30),
            v_rec.lease_token,
            v_rec.fence_version,
            v_rec.estado_inbox,
            v_rec.intentos,
            v_rec.leased_at,
            v_rec.lease_expires_at;
        RETURN;
    END IF;

    -- Caso 3: Evento en RESERVADO, VALIDADO o EN_PROCESO
    -- Detección de colisión de contenido (mismo event_id con diferente hash)
    IF v_rec.canonical_hash IS NOT NULL AND p_canonical_hash IS NOT NULL AND v_rec.canonical_hash <> p_canonical_hash THEN
        RETURN QUERY SELECT
            'COLISION_IDENTIDAD'::VARCHAR(30),
            v_rec.lease_token,
            v_rec.fence_version,
            v_rec.estado_inbox,
            v_rec.intentos,
            v_rec.leased_at,
            v_rec.lease_expires_at;
        RETURN;
    END IF;

    -- Comprobación de vigencia: si aún no transcurren 30 segundos tras el vencimiento
    IF v_now <= (v_rec.lease_expires_at + INTERVAL '30 seconds') THEN
        RETURN QUERY SELECT
            'BLOQUEADO_ACTIVO'::VARCHAR(30),
            v_rec.lease_token,
            v_rec.fence_version,
            v_rec.estado_inbox,
            v_rec.intentos,
            v_rec.leased_at,
            v_rec.lease_expires_at;
        RETURN;
    END IF;

    -- Ha transcurrido > 30s tras vencimiento: verificar límite de 5 intentos
    IF v_rec.intentos >= 5 THEN
        UPDATE reports.inbox_deduplicacion
        SET estado_inbox = 'ANOMALO',
            processed_at = v_now
        WHERE event_id = p_event_id;

        RETURN QUERY SELECT
            'MAX_INTENTOS_EXCEDIDO'::VARCHAR(30),
            v_rec.lease_token,
            v_rec.fence_version,
            'ANOMALO'::VARCHAR(30),
            v_rec.intentos,
            v_rec.leased_at,
            v_rec.lease_expires_at;
        RETURN;
    END IF;

    -- Recuperar lease: incremento monotónico estricto de fence_version
    v_new_token := gen_random_uuid();
    v_new_fence := v_rec.fence_version + 1;

    UPDATE reports.inbox_deduplicacion
    SET lease_token = v_new_token,
        fence_version = v_new_fence,
        intentos = v_rec.intentos + 1,
        leased_at = v_now,
        lease_expires_at = v_new_expires,
        id_recepcion = p_id_recepcion,
        received_at = p_received_at,
        canonical_hash = COALESCE(p_canonical_hash, canonical_hash)
    WHERE event_id = p_event_id;

    RETURN QUERY SELECT
        'REANUDADO_RECUPERADO'::VARCHAR(30),
        v_new_token,
        v_new_fence,
        v_rec.estado_inbox,
        v_rec.intentos + 1,
        v_now,
        v_new_expires;
    RETURN;
END;
$$;

-- --------------------------------------------------------------------
-- 6. Transición Atómica de Estado con Validación Conjunta de Fencing
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_transicionar_inbox(
    p_event_id UUID,
    p_expected_lease_token UUID,
    p_expected_fence_version BIGINT,
    p_expected_estado VARCHAR(30),
    p_nuevo_estado VARCHAR(30),
    p_canonical_hash VARCHAR(64) DEFAULT NULL
)
RETURNS BOOLEAN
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
        RETURN FALSE;
    END IF;

    -- Validación conjunta de fencing y estado esperado
    IF v_rec.lease_token <> p_expected_lease_token OR
       v_rec.fence_version <> p_expected_fence_version OR
       v_rec.estado_inbox <> p_expected_estado THEN
        RETURN FALSE;
    END IF;

    -- Comprobar transiciones válidas documentadas
    IF (p_expected_estado = 'RESERVADO' AND p_nuevo_estado NOT IN ('VALIDADO', 'ANOMALO', 'DESCARTADO')) OR
       (p_expected_estado = 'VALIDADO' AND p_nuevo_estado NOT IN ('EN_PROCESO', 'ANOMALO', 'DESCARTADO')) OR
       (p_expected_estado = 'EN_PROCESO' AND p_nuevo_estado NOT IN ('PROCESADO', 'ANOMALO', 'DESCARTADO')) THEN
        RAISE EXCEPTION 'Transición inválida de estado: de % a % para el evento %', p_expected_estado, p_nuevo_estado, p_event_id
            USING ERRCODE = '22000';
    END IF;

    UPDATE reports.inbox_deduplicacion
    SET estado_inbox = p_nuevo_estado,
        canonical_hash = COALESCE(p_canonical_hash, canonical_hash),
        processed_at = CASE WHEN p_nuevo_estado = 'PROCESADO' THEN v_now ELSE processed_at END
    WHERE event_id = p_event_id;

    RETURN TRUE;
END;
$$;

-- --------------------------------------------------------------------
-- 7. Confirmación de Evento (Cierre Exitoso a PROCESADO)
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_confirmar_evento(
    p_event_id UUID,
    p_lease_token UUID,
    p_fence_version BIGINT
)
RETURNS BOOLEAN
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
        RETURN FALSE;
    END IF;

    -- Fencing: rechazar si token o versión de fencing no coinciden
    IF v_rec.lease_token <> p_lease_token OR v_rec.fence_version <> p_fence_version THEN
        RETURN FALSE;
    END IF;

    -- Idempotencia: rechazar si ya está PROCESADO
    IF v_rec.estado_inbox = 'PROCESADO' THEN
        RETURN FALSE;
    END IF;

    -- Vigencia: rechazar si ha expirado más allá de los 30s de gracia
    IF v_now > (v_rec.lease_expires_at + INTERVAL '30 seconds') THEN
        RETURN FALSE;
    END IF;

    UPDATE reports.inbox_deduplicacion
    SET estado_inbox = 'PROCESADO',
        processed_at = v_now
    WHERE event_id = p_event_id;

    RETURN TRUE;
END;
$$;

-- --------------------------------------------------------------------
-- 8. Renovación de Lease (Heartbeat para procesamiento extendido)
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_renovar_lease(
    p_event_id UUID,
    p_lease_token UUID,
    p_fence_version BIGINT,
    p_extension_seconds INTEGER DEFAULT 60
)
RETURNS BOOLEAN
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
        RETURN FALSE;
    END IF;

    IF v_rec.lease_token <> p_lease_token OR v_rec.fence_version <> p_fence_version THEN
        RETURN FALSE;
    END IF;

    IF v_rec.estado_inbox NOT IN ('RESERVADO', 'VALIDADO', 'EN_PROCESO') THEN
        RETURN FALSE;
    END IF;

    IF v_now > (v_rec.lease_expires_at + INTERVAL '30 seconds') THEN
        RETURN FALSE;
    END IF;

    UPDATE reports.inbox_deduplicacion
    SET lease_expires_at = v_now + (GREATEST(p_extension_seconds, 10) || ' seconds')::INTERVAL
    WHERE event_id = p_event_id;

    RETURN TRUE;
END;
$$;

-- --------------------------------------------------------------------
-- 9. Registro de Candidato y Detección de Colisión Causal
-- Posición causal única: (aggregate_type, aggregate_id, aggregate_version)
-- No usa ON CONFLICT DO NOTHING: detecta y alerta colisiones explícitas.
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_registrar_candidato(
    p_event_id UUID,
    p_aggregate_type VARCHAR(50),
    p_aggregate_id VARCHAR(50),
    p_aggregate_version BIGINT,
    p_payload JSONB,
    p_canonical_hash VARCHAR(64),
    p_byte_length INTEGER
)
RETURNS TABLE (
    out_resultado VARCHAR(30),
    out_id_candidato BIGINT
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
DECLARE
    v_existing_agg RECORD;
    v_existing_evt RECORD;
    v_id BIGINT;
BEGIN
    PERFORM pg_advisory_xact_lock_shared(918273, 1);

    -- 1. Verificar si ya existe este event_id
    SELECT id_candidato, aggregate_type, aggregate_id, aggregate_version
    INTO v_existing_evt
    FROM reports.evento_candidato
    WHERE event_id = p_event_id;

    IF FOUND THEN
        RETURN QUERY SELECT 'EVENT_ID_DUPLICADO'::VARCHAR(30), v_existing_evt.id_candidato;
        RETURN;
    END IF;

    -- 2. Verificar colisión causal: misma versión del mismo agregado por otro evento
    SELECT id_candidato, event_id
    INTO v_existing_agg
    FROM reports.evento_candidato
    WHERE aggregate_type = p_aggregate_type
      AND aggregate_id = p_aggregate_id
      AND aggregate_version = p_aggregate_version;

    IF FOUND THEN
        RETURN QUERY SELECT 'COLISION_CAUSAL'::VARCHAR(30), v_existing_agg.id_candidato;
        RETURN;
    END IF;

    -- 3. Inserción normal
    INSERT INTO reports.evento_candidato (
        event_id,
        aggregate_type,
        aggregate_id,
        aggregate_version,
        payload,
        canonical_hash,
        byte_length,
        causal_status,
        creado_en,
        registrado_en
    ) VALUES (
        p_event_id,
        p_aggregate_type,
        p_aggregate_id,
        p_aggregate_version,
        p_payload,
        p_canonical_hash,
        p_byte_length,
        'PENDIENTE',
        clock_timestamp(),
        clock_timestamp()
    ) RETURNING id_candidato INTO v_id;

    RETURN QUERY SELECT 'REGISTRADO'::VARCHAR(30), v_id;
    RETURN;
END;
$$;

-- --------------------------------------------------------------------
-- 10. Persistencia Idempotente de Anomalías con Identidad de Operador
-- --------------------------------------------------------------------
CREATE OR REPLACE FUNCTION reports.fn_registrar_anomalia(
    p_idempotency_key VARCHAR(128),
    p_id_recepcion BIGINT,
    p_received_at TIMESTAMPTZ(6),
    p_event_id UUID,
    p_correlation_id UUID,
    p_aggregate_type VARCHAR(50),
    p_aggregate_id VARCHAR(50),
    p_expected_version BIGINT,
    p_received_version BIGINT,
    p_tipo_anomalia VARCHAR(50),
    p_severidad VARCHAR(20),
    p_alcance_anomalia VARCHAR(30),
    p_raw_message_bytes BYTEA,
    p_descripcion_error TEXT,
    p_operador_id UUID DEFAULT NULL
)
RETURNS TABLE (
    out_id_anomalia BIGINT,
    out_es_nuevo BOOLEAN,
    out_intentos INTEGER
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = reports, pg_temp
AS $$
DECLARE
    v_op_id UUID := p_operador_id;
    v_id BIGINT;
    v_intentos INTEGER;
    v_es_nuevo BOOLEAN;
BEGIN
    IF v_op_id IS NULL THEN
        BEGIN
            v_op_id := NULLIF(current_setting('app.current_operator_id', true), '')::UUID;
        EXCEPTION WHEN OTHERS THEN
            v_op_id := NULL;
        END;
    END IF;

    INSERT INTO reports.anomalia_evento (
        idempotency_key,
        id_recepcion,
        received_at,
        event_id,
        correlation_id,
        aggregate_type,
        aggregate_id,
        expected_version,
        received_version,
        tipo_anomalia,
        severidad,
        alcance_anomalia,
        raw_message_bytes,
        descripcion_error,
        operador_id,
        detectado_en,
        intentos_observados
    ) VALUES (
        p_idempotency_key,
        p_id_recepcion,
        p_received_at,
        p_event_id,
        p_correlation_id,
        p_aggregate_type,
        p_aggregate_id,
        p_expected_version,
        p_received_version,
        p_tipo_anomalia,
        p_severidad,
        p_alcance_anomalia,
        p_raw_message_bytes,
        p_descripcion_error,
        v_op_id,
        clock_timestamp(),
        1
    )
    ON CONFLICT (idempotency_key) DO UPDATE
    SET intentos_observados = reports.anomalia_evento.intentos_observados + 1
    RETURNING id_anomalia, (xmax = 0), intentos_observados
    INTO v_id, v_es_nuevo, v_intentos;

    RETURN QUERY SELECT v_id, v_es_nuevo, v_intentos;
END;
$$;

-- --------------------------------------------------------------------
-- 11. Seguridad y Privilegios Mínimos Efectivos
-- Propiedad: reports_owner
-- search_path: reports, pg_temp
-- PUBLIC: REVOKE EXECUTE
-- reports_app: GRANT EXECUTE exclusivamente
-- --------------------------------------------------------------------
ALTER FUNCTION reports.fn_adquirir_lock_escritor_compartido() OWNER TO reports_owner;
ALTER FUNCTION reports.fn_adquirir_lock_exclusivo_global() OWNER TO reports_owner;
ALTER FUNCTION reports.fn_adquirir_lock_corte() OWNER TO reports_owner;
ALTER FUNCTION reports.fn_registrar_recepcion(TIMESTAMPTZ(6), UUID, BYTEA, VARCHAR(64), JSONB, BYTEA, VARCHAR(64), BOOLEAN) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_adquirir_lease(UUID, BIGINT, TIMESTAMPTZ(6), VARCHAR(64), INTEGER) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_transicionar_inbox(UUID, UUID, BIGINT, VARCHAR(30), VARCHAR(30), VARCHAR(64)) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_confirmar_evento(UUID, UUID, BIGINT) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_renovar_lease(UUID, UUID, BIGINT, INTEGER) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_registrar_candidato(UUID, VARCHAR(50), VARCHAR(50), BIGINT, JSONB, VARCHAR(64), INTEGER) OWNER TO reports_owner;
ALTER FUNCTION reports.fn_registrar_anomalia(VARCHAR(128), BIGINT, TIMESTAMPTZ(6), UUID, UUID, VARCHAR(50), VARCHAR(50), BIGINT, BIGINT, VARCHAR(50), VARCHAR(20), VARCHAR(30), BYTEA, TEXT, UUID) OWNER TO reports_owner;

REVOKE ALL ON FUNCTION reports.fn_adquirir_lock_escritor_compartido() FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_adquirir_lock_exclusivo_global() FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_adquirir_lock_corte() FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_registrar_recepcion(TIMESTAMPTZ(6), UUID, BYTEA, VARCHAR(64), JSONB, BYTEA, VARCHAR(64), BOOLEAN) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_adquirir_lease(UUID, BIGINT, TIMESTAMPTZ(6), VARCHAR(64), INTEGER) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_transicionar_inbox(UUID, UUID, BIGINT, VARCHAR(30), VARCHAR(30), VARCHAR(64)) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_confirmar_evento(UUID, UUID, BIGINT) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_renovar_lease(UUID, UUID, BIGINT, INTEGER) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_registrar_candidato(UUID, VARCHAR(50), VARCHAR(50), BIGINT, JSONB, VARCHAR(64), INTEGER) FROM PUBLIC;
REVOKE ALL ON FUNCTION reports.fn_registrar_anomalia(VARCHAR(128), BIGINT, TIMESTAMPTZ(6), UUID, UUID, VARCHAR(50), VARCHAR(50), BIGINT, BIGINT, VARCHAR(50), VARCHAR(20), VARCHAR(30), BYTEA, TEXT, UUID) FROM PUBLIC;

GRANT EXECUTE ON FUNCTION reports.fn_adquirir_lock_escritor_compartido() TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_adquirir_lock_exclusivo_global() TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_adquirir_lock_corte() TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_registrar_recepcion(TIMESTAMPTZ(6), UUID, BYTEA, VARCHAR(64), JSONB, BYTEA, VARCHAR(64), BOOLEAN) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_adquirir_lease(UUID, BIGINT, TIMESTAMPTZ(6), VARCHAR(64), INTEGER) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_transicionar_inbox(UUID, UUID, BIGINT, VARCHAR(30), VARCHAR(30), VARCHAR(64)) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_confirmar_evento(UUID, UUID, BIGINT) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_renovar_lease(UUID, UUID, BIGINT, INTEGER) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_registrar_candidato(UUID, VARCHAR(50), VARCHAR(50), BIGINT, JSONB, VARCHAR(64), INTEGER) TO reports_app;
GRANT EXECUTE ON FUNCTION reports.fn_registrar_anomalia(VARCHAR(128), BIGINT, TIMESTAMPTZ(6), UUID, UUID, VARCHAR(50), VARCHAR(50), BIGINT, BIGINT, VARCHAR(50), VARCHAR(20), VARCHAR(30), BYTEA, TEXT, UUID) TO reports_app;

DO $$
BEGIN
    IF CURRENT_USER = 'reports_owner' THEN
        RESET ROLE;
    END IF;
END
$$;
