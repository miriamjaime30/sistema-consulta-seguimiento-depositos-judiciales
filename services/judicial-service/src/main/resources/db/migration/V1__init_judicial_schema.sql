-- =============================================================================
-- V1__init_judicial_schema.sql
-- Microservicio: judicial-service
-- Dominio: Corte Superior de Justicia de Ayacucho
-- Sistema: Web de Consulta y Seguimiento de Depósitos Judiciales
-- Especificación de Arquitectura: TASK-JUD-01-R1 a R11 y TASK-JUD-02-R1
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. TABLA: beneficiario
-- Justiciables receptores de depósitos. id_usuario vincula lógicamente con Identity.
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS beneficiario (
    id_beneficiario     BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id_usuario          UUID                     NULL UNIQUE,
    dni                 VARCHAR(8)               NOT NULL UNIQUE,
    nombres             VARCHAR(100)             NOT NULL,
    apellidos           VARCHAR(100)             NOT NULL,
    telefono            VARCHAR(20)              NULL,
    correo              VARCHAR(150)             NULL,
    direccion           VARCHAR(255)             NULL,
    creado_en           TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    actualizado_en      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_beneficiario_dni_longitud CHECK (length(dni) = 8)
);

CREATE INDEX IF NOT EXISTS idx_beneficiario_dni ON beneficiario (dni);
CREATE INDEX IF NOT EXISTS idx_beneficiario_usuario ON beneficiario (id_usuario);

-- -----------------------------------------------------------------------------
-- 2. TABLA: expediente
-- Raíz agregada judicial. Código de distrito judicial configurable (DT-01).
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS expediente (
    id_expediente            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    numero_expediente        VARCHAR(40)              NOT NULL UNIQUE,
    anio                     SMALLINT                 NOT NULL,
    codigo_distrito_judicial VARCHAR(10)              NOT NULL,
    tipo_organo              VARCHAR(5)               NOT NULL,
    especialidad             VARCHAR(10)              NOT NULL,
    numero_juzgado           VARCHAR(5)               NOT NULL,
    estado                   VARCHAR(30)              NOT NULL DEFAULT 'EN_TRAMITE',
    materia                  VARCHAR(150)             NULL,
    juez                     VARCHAR(150)             NULL,
    secretario               VARCHAR(150)             NULL,
    creado_en                TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    actualizado_en           TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_expediente_numero ON expediente (numero_expediente);
CREATE INDEX IF NOT EXISTS idx_expediente_anio_distrito ON expediente (anio, codigo_distrito_judicial);

-- -----------------------------------------------------------------------------
-- 3. TABLA: beneficiario_expediente
-- Asociación temporal y autorización procesal para consulta (DT-11, R1-R11).
-- Soporta trazabilidad histórica de múltiples periodos de vinculación mediante
-- índice parcial único exclusivo para asociaciones con estado ACTIVO.
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS beneficiario_expediente (
    id_relacion           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id_beneficiario       BIGINT                   NOT NULL REFERENCES beneficiario(id_beneficiario) ON DELETE RESTRICT,
    id_expediente         BIGINT                   NOT NULL REFERENCES expediente(id_expediente) ON DELETE RESTRICT,
    relacion_expediente   VARCHAR(50)              NOT NULL,
    fecha_asociacion      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    fecha_inicio          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    fecha_fin             TIMESTAMP WITH TIME ZONE NULL,
    estado_asociacion     VARCHAR(30)              NOT NULL DEFAULT 'ACTIVO',
    autorizado            BOOLEAN                  NOT NULL DEFAULT FALSE,
    motivo_desvinculacion TEXT                     NULL,
    observacion           TEXT                     NULL,
    creado_en             TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_asociacion_estado CHECK (estado_asociacion IN ('ACTIVO', 'INACTIVO', 'REVOCADO')),
    CONSTRAINT chk_asociacion_rango_fechas CHECK (fecha_fin IS NULL OR fecha_fin >= fecha_inicio)
);

CREATE INDEX IF NOT EXISTS idx_benef_exp_consulta ON beneficiario_expediente (id_expediente, id_beneficiario, autorizado, estado_asociacion);
CREATE INDEX IF NOT EXISTS idx_benef_exp_historial ON beneficiario_expediente (id_beneficiario, id_expediente, fecha_inicio DESC);

-- Restricción única parcial: garantiza que no coexistan dos asociaciones ACTIVAS para el mismo par
CREATE UNIQUE INDEX IF NOT EXISTS uq_beneficiario_expediente_activo 
    ON beneficiario_expediente (id_beneficiario, id_expediente) 
    WHERE estado_asociacion = 'ACTIVO';

-- -----------------------------------------------------------------------------
-- 4. TABLA: deposito_judicial
-- Registro de control en curso con versión optimista para concurrencia.
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS deposito_judicial (
    id_deposito               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id_expediente             BIGINT                   NOT NULL REFERENCES expediente(id_expediente) ON DELETE RESTRICT,
    id_beneficiario           BIGINT                   NULL REFERENCES beneficiario(id_beneficiario) ON DELETE RESTRICT,
    numero_deposito           VARCHAR(50)              NOT NULL UNIQUE,
    depositante               VARCHAR(150)             NOT NULL,
    moneda                    VARCHAR(10)              NOT NULL DEFAULT 'PEN',
    monto                     NUMERIC(12,2)            NOT NULL,
    estado_deposito           VARCHAR(40)              NOT NULL DEFAULT 'PENDIENTE_PROVEIDO',
    fecha_emision             TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    fecha_ultima_verificacion TIMESTAMP WITH TIME ZONE NULL,
    version_control           BIGINT                   NOT NULL DEFAULT 0,
    observacion               TEXT                     NULL,
    creado_en                 TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    actualizado_en            TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_deposito_monto_positivo CHECK (monto > 0),
    CONSTRAINT chk_deposito_estado CHECK (estado_deposito IN ('PENDIENTE_PROVEIDO', 'DISPONIBLE_COBRO', 'COBRADO_TOTAL', 'OBSERVADO', 'ANULADO'))
);

CREATE INDEX IF NOT EXISTS idx_deposito_expediente ON deposito_judicial (id_expediente);
CREATE INDEX IF NOT EXISTS idx_deposito_beneficiario ON deposito_judicial (id_beneficiario);
CREATE INDEX IF NOT EXISTS idx_deposito_estado ON deposito_judicial (estado_deposito);

-- -----------------------------------------------------------------------------
-- 5. TABLA: deposito_version
-- Versiones inmutables de datos sustantivos de depósitos aprobados (DT-03).
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS deposito_version (
    id_version            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id_deposito           BIGINT                   NOT NULL REFERENCES deposito_judicial(id_deposito) ON DELETE RESTRICT,
    numero_deposito       VARCHAR(50)              NOT NULL,
    organo_jurisdiccional VARCHAR(150)             NOT NULL,
    secretario            VARCHAR(100)             NOT NULL,
    demandante            VARCHAR(150)             NOT NULL,
    demandado             VARCHAR(150)             NOT NULL,
    depositante           VARCHAR(150)             NOT NULL,
    moneda                VARCHAR(10)              NOT NULL,
    monto                 NUMERIC(12,2)            NOT NULL,
    motivo_deposito       VARCHAR(200)             NULL,
    proveido_archivo_uuid UUID                     NULL,
    proveido_hash_sha256  VARCHAR(64)              NULL,
    es_vigente            BOOLEAN                  NOT NULL DEFAULT TRUE,
    creado_en             TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_deposito_version_monto_positivo CHECK (monto > 0)
);

CREATE INDEX IF NOT EXISTS idx_deposito_version_deposito ON deposito_version (id_deposito);
CREATE UNIQUE INDEX IF NOT EXISTS uq_deposito_version_vigente ON deposito_version (id_deposito) WHERE es_vigente = TRUE;

-- -----------------------------------------------------------------------------
-- 6. TABLA: solicitud_cambio
-- Flujo de cuatro ojos para altas, rectificaciones o anulaciones.
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS solicitud_cambio (
    id_solicitud_cambio     BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id_deposito             BIGINT                   NULL REFERENCES deposito_judicial(id_deposito) ON DELETE RESTRICT,
    id_expediente           BIGINT                   NULL REFERENCES expediente(id_expediente) ON DELETE RESTRICT,
    id_usuario_registra     UUID                     NOT NULL,
    id_usuario_valida       UUID                     NULL,
    tipo_cambio             VARCHAR(50)              NOT NULL,
    datos_anteriores        JSONB                    NULL,
    datos_propuestos        JSONB                    NOT NULL,
    estado_solicitud        VARCHAR(30)              NOT NULL DEFAULT 'PENDIENTE',
    fecha_registro          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    fecha_validacion        TIMESTAMP WITH TIME ZONE NULL,
    motivo_observacion      TEXT                     NULL,
    documento_sustento_uuid UUID                     NULL,
    documento_hash_sha256   VARCHAR(64)              NULL,
    CONSTRAINT chk_solicitud_objetivo CHECK (id_deposito IS NOT NULL OR id_expediente IS NOT NULL),
    CONSTRAINT chk_solicitud_estado CHECK (estado_solicitud IN ('PENDIENTE', 'APROBADA', 'OBSERVADA', 'RECHAZADA')),
    CONSTRAINT chk_solicitud_tipo CHECK (tipo_cambio IN ('ALTA_DEPOSITO', 'MODIFICACION_DEPOSITO', 'ANULACION_DEPOSITO')),
    CONSTRAINT chk_solicitud_cuatro_ojos CHECK (estado_solicitud <> 'APROBADA' OR (id_usuario_valida IS NOT NULL AND id_usuario_valida <> id_usuario_registra))
);

CREATE INDEX IF NOT EXISTS idx_solicitud_deposito ON solicitud_cambio (id_deposito);
CREATE INDEX IF NOT EXISTS idx_solicitud_estado ON solicitud_cambio (estado_solicitud);

-- -----------------------------------------------------------------------------
-- 7. TABLA: historial_deposito
-- Bitácora inmutable append-only de transiciones de estado de depósitos.
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS historial_deposito (
    id_historial        BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id_deposito         BIGINT                   NOT NULL REFERENCES deposito_judicial(id_deposito) ON DELETE RESTRICT,
    id_usuario          UUID                     NOT NULL,
    id_solicitud_cambio BIGINT                   NULL REFERENCES solicitud_cambio(id_solicitud_cambio) ON DELETE RESTRICT,
    estado_anterior     VARCHAR(40)              NULL,
    estado_nuevo        VARCHAR(40)              NOT NULL,
    fecha_cambio        TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    observacion         TEXT                     NULL
);

CREATE INDEX IF NOT EXISTS idx_historial_deposito ON historial_deposito (id_deposito, fecha_cambio);

-- -----------------------------------------------------------------------------
-- 8. TABLA: outbox_event
-- Publicador transaccional confiable hacia RabbitMQ con leasing atómico (R11).
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS outbox_event (
    id_evento           UUID                     PRIMARY KEY DEFAULT gen_random_uuid(),
    tipo_evento         VARCHAR(100)             NOT NULL,
    agregado_tipo       VARCHAR(50)              NOT NULL,
    agregado_id         VARCHAR(100)             NOT NULL,
    payload             JSONB                    NOT NULL,
    estado_publicacion  VARCHAR(20)              NOT NULL DEFAULT 'PENDIENTE',
    reintentos          INTEGER                  NOT NULL DEFAULT 0,
    max_reintentos      INTEGER                  NOT NULL DEFAULT 5,
    proximo_intento_en  TIMESTAMP WITH TIME ZONE NULL,
    bloqueado_hasta     TIMESTAMP WITH TIME ZONE NULL,
    token_lease         UUID                     NULL,
    reservado_por       VARCHAR(100)             NULL,
    ultimo_error        TEXT                     NULL,
    creado_en           TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    publicado_en        TIMESTAMP WITH TIME ZONE NULL,

    CONSTRAINT chk_outbox_estado 
        CHECK (estado_publicacion IN ('PENDIENTE', 'EN_PROCESO', 'PUBLICADO', 'FALLIDO')),
    CONSTRAINT chk_outbox_reintentos_pos 
        CHECK (reintentos >= 0 AND max_reintentos >= 1),
    CONSTRAINT chk_outbox_reintentos_techo 
        CHECK (reintentos <= max_reintentos),
    CONSTRAINT chk_outbox_pendiente_coherencia 
        CHECK (
            estado_publicacion <> 'PENDIENTE' OR (
                token_lease IS NULL AND
                reservado_por IS NULL AND
                bloqueado_hasta IS NULL AND
                proximo_intento_en IS NOT NULL
            )
        ),
    CONSTRAINT chk_outbox_en_proceso_coherencia 
        CHECK (
            estado_publicacion <> 'EN_PROCESO' OR (
                token_lease IS NOT NULL AND
                reservado_por IS NOT NULL AND
                bloqueado_hasta IS NOT NULL AND
                proximo_intento_en IS NULL
            )
        ),
    CONSTRAINT chk_outbox_publicado_coherencia 
        CHECK (
            (estado_publicacion = 'PUBLICADO' AND
                token_lease IS NULL AND
                reservado_por IS NULL AND
                bloqueado_hasta IS NULL AND
                proximo_intento_en IS NULL AND
                publicado_en IS NOT NULL)
            OR
            (estado_publicacion <> 'PUBLICADO' AND
                publicado_en IS NULL)
        ),
    CONSTRAINT chk_outbox_fallido_coherencia 
        CHECK (
            estado_publicacion <> 'FALLIDO' OR (
                token_lease IS NULL AND
                reservado_por IS NULL AND
                bloqueado_hasta IS NULL AND
                proximo_intento_en IS NULL AND
                ultimo_error IS NOT NULL AND
                reintentos >= max_reintentos
            )
        )
);

CREATE INDEX IF NOT EXISTS idx_outbox_polling_pendiente 
    ON outbox_event (proximo_intento_en, creado_en)
    WHERE estado_publicacion = 'PENDIENTE';

CREATE INDEX IF NOT EXISTS idx_outbox_lease_expirado 
    ON outbox_event (bloqueado_hasta)
    WHERE estado_publicacion = 'EN_PROCESO';

-- -----------------------------------------------------------------------------
-- 9. TABLA: auditoria_judicial
-- Pista de auditoría legal append-only inmutable de Judicial Service.
-- Nombre canónico unificado conforme a TASK-JUD-02-R1.
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS auditoria_judicial (
    id_auditoria        BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id_usuario          UUID                     NOT NULL,
    accion              VARCHAR(100)             NOT NULL,
    entidad             VARCHAR(60)              NOT NULL,
    id_entidad          VARCHAR(100)             NULL,
    fecha_operacion     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    detalle             JSONB                    NULL,
    direccion_ip        VARCHAR(45)              NULL
);

CREATE INDEX IF NOT EXISTS idx_auditoria_judicial_entidad ON auditoria_judicial (entidad, id_entidad);
CREATE INDEX IF NOT EXISTS idx_auditoria_judicial_fecha ON auditoria_judicial (fecha_operacion);
CREATE INDEX IF NOT EXISTS idx_auditoria_judicial_usuario ON auditoria_judicial (id_usuario);

-- Vista de compatibilidad para consultas históricas sobre 'auditoria'
CREATE OR REPLACE VIEW auditoria AS 
    SELECT * FROM auditoria_judicial;

-- =============================================================================
-- TRIGGERS DE INMUTABILIDAD Y PROTECCIÓN DE DATOS POSTGRESQL 16 (R1-R11)
-- =============================================================================

-- 1. Inmutabilidad sustantiva en deposito_version (solo es_vigente puede cambiar de TRUE a FALSE)
CREATE OR REPLACE FUNCTION fn_prevent_deposito_version_tampering()
RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Violación de inmutabilidad: Prohibida la eliminación física de registros en deposito_version (R1-R11).'
            USING ERRCODE = '23514';
    ELSIF TG_OP = 'UPDATE' THEN
        -- Verificar que los 14 campos sustantivos permanezcan estrictamente intactos
        IF NEW.id_version IS DISTINCT FROM OLD.id_version OR
           NEW.id_deposito IS DISTINCT FROM OLD.id_deposito OR
           NEW.numero_deposito IS DISTINCT FROM OLD.numero_deposito OR
           NEW.organo_jurisdiccional IS DISTINCT FROM OLD.organo_jurisdiccional OR
           NEW.secretario IS DISTINCT FROM OLD.secretario OR
           NEW.demandante IS DISTINCT FROM OLD.demandante OR
           NEW.demandado IS DISTINCT FROM OLD.demandado OR
           NEW.depositante IS DISTINCT FROM OLD.depositante OR
           NEW.moneda IS DISTINCT FROM OLD.moneda OR
           NEW.monto IS DISTINCT FROM OLD.monto OR
           NEW.motivo_deposito IS DISTINCT FROM OLD.motivo_deposito OR
           NEW.proveido_archivo_uuid IS DISTINCT FROM OLD.proveido_archivo_uuid OR
           NEW.proveido_hash_sha256 IS DISTINCT FROM OLD.proveido_hash_sha256 OR
           NEW.creado_en IS DISTINCT FROM OLD.creado_en THEN
            RAISE EXCEPTION 'Violación de inmutabilidad: En deposito_version únicamente se permite actualizar la columna es_vigente (R1-R11).'
                USING ERRCODE = '23514';
        END IF;

        -- Transición unidireccional estricta de es_vigente: exclusivamente TRUE -> FALSE
        IF NOT (OLD.es_vigente = TRUE AND NEW.es_vigente = FALSE) THEN
            RAISE EXCEPTION 'Violación de inmutabilidad: La columna es_vigente solo admite la transición unidireccional de TRUE a FALSE (versión histórica inmutable).'
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_deposito_version_inmutabilidad ON deposito_version;
CREATE TRIGGER trg_deposito_version_inmutabilidad
BEFORE UPDATE OR DELETE ON deposito_version
FOR EACH ROW EXECUTE FUNCTION fn_prevent_deposito_version_tampering();

-- 2. Inmutabilidad absoluta append-only en historial_deposito
CREATE OR REPLACE FUNCTION fn_prevent_historial_deposito_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'Violación de inmutabilidad: historial_deposito es una bitácora estrictamente inmutable y append-only (R1-R11).'
        USING ERRCODE = '23514';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_historial_deposito_inmutabilidad ON historial_deposito;
CREATE TRIGGER trg_historial_deposito_inmutabilidad
BEFORE UPDATE OR DELETE ON historial_deposito
FOR EACH ROW EXECUTE FUNCTION fn_prevent_historial_deposito_mutation();

-- 3. Inmutabilidad absoluta append-only en auditoria_judicial
CREATE OR REPLACE FUNCTION fn_prevent_auditoria_judicial_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'Violación de inmutabilidad: auditoria_judicial es una pista de auditoría legal estrictamente append-only (R1-R11).'
        USING ERRCODE = '23514';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_auditoria_judicial_inmutabilidad ON auditoria_judicial;
CREATE TRIGGER trg_auditoria_judicial_inmutabilidad
BEFORE UPDATE OR DELETE ON auditoria_judicial
FOR EACH ROW EXECUTE FUNCTION fn_prevent_auditoria_judicial_mutation();

-- 4. Prohibición de eliminación física en expediente y deposito_judicial
CREATE OR REPLACE FUNCTION fn_prevent_physical_deletion()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'Violación de integridad procesal: Prohibida la eliminación física de registros judiciales en % (R1-R11).', TG_TABLE_NAME
        USING ERRCODE = '23514';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_expediente_no_delete ON expediente;
CREATE TRIGGER trg_expediente_no_delete
BEFORE DELETE ON expediente
FOR EACH ROW EXECUTE FUNCTION fn_prevent_physical_deletion();

DROP TRIGGER IF EXISTS trg_deposito_judicial_no_delete ON deposito_judicial;
CREATE TRIGGER trg_deposito_judicial_no_delete
BEFORE DELETE ON deposito_judicial
FOR EACH ROW EXECUTE FUNCTION fn_prevent_physical_deletion();
