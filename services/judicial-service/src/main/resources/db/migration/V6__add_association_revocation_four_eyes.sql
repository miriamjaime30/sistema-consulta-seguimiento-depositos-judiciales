-- ═════════════════════════════════════════════════════════════════════════════
-- V6: Extensión de solicitud_cambio y beneficiario_expediente para revocación
--     de asociaciones mediante flujo cuatro ojos (TASK-RBAC-04 §4).
--
-- Microservicio: judicial-service
-- Proyecto: SCS_CorteSuperiorJusticia
--
-- ESPECIFICACIÓN:
--   1. beneficiario_expediente:
--      - Columnas aditivas de autoría y trazabilidad de revocación:
--        id_usuario_registra, id_usuario_revoca, id_solicitud_revocacion.
--      - Restricción chk_benef_exp_revocado_desautorizado.
--      - Trigger BEFORE DELETE usando fn_prevent_physical_deletion().
--   2. solicitud_cambio:
--      - Columna id_relacion FK -> beneficiario_expediente(id_relacion) ON DELETE RESTRICT.
--      - Actualización de chk_solicitud_tipo con 'REVOCACION_ASOCIACION'.
--      - Actualización de chk_solicitud_objetivo para coherencia depósito vs relación.
--      - Refuerzo de chk_solicitud_cuatro_ojos sobre resoluciones válidas.
--      - Índice único parcial uq_solicitud_revocacion_abierta sobre (id_relacion)
--        WHERE tipo_cambio = 'REVOCACION_ASOCIACION'
--          AND id_relacion IS NOT NULL
--          AND estado_solicitud IN ('PENDIENTE', 'OBSERVADA').
--      - Trigger BEFORE DELETE usando fn_prevent_physical_deletion().
--   3. Concurrencia:
--      - Controlada en aplicación con bloqueo pesimista ordenado (SELECT FOR UPDATE:
--        solicitud_cambio -> beneficiario_expediente), sin columnas @Version redundantes.
-- ═════════════════════════════════════════════════════════════════════════════

SET LOCAL lock_timeout = '5s';

-- ── 1. Trazabilidad en beneficiario_expediente ────────────────────────────────
ALTER TABLE beneficiario_expediente
    ADD COLUMN IF NOT EXISTS id_usuario_registra UUID NULL,
    ADD COLUMN IF NOT EXISTS id_usuario_revoca UUID NULL,
    ADD COLUMN IF NOT EXISTS id_solicitud_revocacion BIGINT NULL;

COMMENT ON COLUMN beneficiario_expediente.id_usuario_registra IS 'UUID del usuario (JWT sub) que creó la asociación.';
COMMENT ON COLUMN beneficiario_expediente.id_usuario_revoca IS 'UUID del validador que aprobó la revocación cuatro ojos de la asociación.';
COMMENT ON COLUMN beneficiario_expediente.id_solicitud_revocacion IS 'Referencia a la solicitud_cambio aprobada que originó la revocación.';

-- ── 2. Vínculo e invariantes cuatro ojos en solicitud_cambio ──────────────────
ALTER TABLE solicitud_cambio
    ADD COLUMN IF NOT EXISTS id_relacion BIGINT NULL REFERENCES beneficiario_expediente(id_relacion) ON DELETE RESTRICT;

COMMENT ON COLUMN solicitud_cambio.id_relacion IS 'Asociación beneficiario_expediente objetivo cuando tipo_cambio = REVOCACION_ASOCIACION.';

ALTER TABLE solicitud_cambio
    DROP CONSTRAINT IF EXISTS chk_solicitud_tipo;

ALTER TABLE solicitud_cambio
    ADD CONSTRAINT chk_solicitud_tipo CHECK (
        tipo_cambio IN (
            'ALTA_DEPOSITO',
            'MODIFICACION_DEPOSITO',
            'ANULACION_DEPOSITO',
            'REVOCACION_ASOCIACION'
        )
    );

ALTER TABLE solicitud_cambio
    DROP CONSTRAINT IF EXISTS chk_solicitud_objetivo;

ALTER TABLE solicitud_cambio
    ADD CONSTRAINT chk_solicitud_objetivo CHECK (
        (
            tipo_cambio = 'REVOCACION_ASOCIACION'
            AND id_relacion IS NOT NULL
            AND id_deposito IS NULL
        )
        OR (
            tipo_cambio <> 'REVOCACION_ASOCIACION'
            AND id_relacion IS NULL
            AND (id_deposito IS NOT NULL OR id_expediente IS NOT NULL)
        )
    );

ALTER TABLE solicitud_cambio
    DROP CONSTRAINT IF EXISTS chk_solicitud_cuatro_ojos;

ALTER TABLE solicitud_cambio
    ADD CONSTRAINT chk_solicitud_cuatro_ojos CHECK (
        estado_solicitud = 'PENDIENTE'
        OR (id_usuario_valida IS NOT NULL AND id_usuario_valida <> id_usuario_registra)
    );

-- ── 3. FK inversa y restricción de integridad de estado en beneficiario_expediente ─
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'fk_benef_exp_solicitud_revocacion'
          AND conrelid = 'beneficiario_expediente'::regclass
    ) THEN
        ALTER TABLE beneficiario_expediente
            ADD CONSTRAINT fk_benef_exp_solicitud_revocacion
            FOREIGN KEY (id_solicitud_revocacion)
            REFERENCES solicitud_cambio(id_solicitud_cambio)
            ON DELETE RESTRICT;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'chk_benef_exp_revocado_desautorizado'
          AND conrelid = 'beneficiario_expediente'::regclass
    ) THEN
        ALTER TABLE beneficiario_expediente
            ADD CONSTRAINT chk_benef_exp_revocado_desautorizado
            CHECK (estado_asociacion <> 'REVOCADO' OR (autorizado = FALSE AND fecha_fin IS NOT NULL));
    END IF;
END $$;

-- ── 4. Índices de consulta y unicidad de solicitudes abiertas ─────────────────
CREATE INDEX IF NOT EXISTS idx_solicitud_relacion
    ON solicitud_cambio (id_relacion);

CREATE INDEX IF NOT EXISTS idx_benef_exp_solicitud_revocacion
    ON beneficiario_expediente (id_solicitud_revocacion);

CREATE UNIQUE INDEX IF NOT EXISTS uq_solicitud_revocacion_abierta
    ON solicitud_cambio (id_relacion)
    WHERE tipo_cambio = 'REVOCACION_ASOCIACION'
      AND id_relacion IS NOT NULL
      AND estado_solicitud IN ('PENDIENTE', 'OBSERVADA');

-- ── 5. Protección anti-eliminación física de historial ─────────────────────────
DROP TRIGGER IF EXISTS trg_beneficiario_expediente_no_delete ON beneficiario_expediente;
CREATE TRIGGER trg_beneficiario_expediente_no_delete
BEFORE DELETE ON beneficiario_expediente
FOR EACH ROW EXECUTE FUNCTION fn_prevent_physical_deletion();

DROP TRIGGER IF EXISTS trg_solicitud_cambio_no_delete ON solicitud_cambio;
CREATE TRIGGER trg_solicitud_cambio_no_delete
BEFORE DELETE ON solicitud_cambio
FOR EACH ROW EXECUTE FUNCTION fn_prevent_physical_deletion();
