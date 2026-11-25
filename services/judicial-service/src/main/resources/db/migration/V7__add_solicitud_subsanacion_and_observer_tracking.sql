-- ═════════════════════════════════════════════════════════════════════════════
-- V7: Flujo explícito de subsanación, reenvío y trazabilidad de múltiples
--     validadores observadores para solicitudes REVOCACION_ASOCIACION (TASK-RBAC-07).
--
-- Microservicio: judicial-service
-- Proyecto: SCS_CorteSuperiorJusticia
--
-- ESPECIFICACIÓN:
--   1. Conserva inmutables V1–V6 y los campos originales de propuesta en solicitud_cambio.
--   2. Agrega columnas aditivas para:
--      - Identidad y fecha del último validador observador (sin sobrescribirse al aprobar/rechazar).
--      - Lista acumulada de todos los UUID de validadores observadores (JSONB) para
--        impedir que cualquier observador previo apruebe tras la subsanación.
--      - Identidad, fecha, respuesta textual y hash SHA-256 opcional de subsanación.
--      - Motivo de resolución final separado y contador de ronda de revisión.
--   3. Refuerza chk_solicitud_cuatro_ojos en PostgreSQL 16 para bloquear autoaprobación
--      del solicitante original, del usuario subsanador y de cualquier observador previo.
-- ═════════════════════════════════════════════════════════════════════════════

SET LOCAL lock_timeout = '5s';

ALTER TABLE solicitud_cambio
    ADD COLUMN IF NOT EXISTS id_usuario_observa UUID NULL,
    ADD COLUMN IF NOT EXISTS fecha_observacion TIMESTAMP WITH TIME ZONE NULL,
    ADD COLUMN IF NOT EXISTS id_usuario_subsana UUID NULL,
    ADD COLUMN IF NOT EXISTS fecha_subsanacion TIMESTAMP WITH TIME ZONE NULL,
    ADD COLUMN IF NOT EXISTS respuesta_subsanacion TEXT NULL,
    ADD COLUMN IF NOT EXISTS documento_subsanacion_hash_sha256 VARCHAR(64) NULL,
    ADD COLUMN IF NOT EXISTS motivo_resolucion TEXT NULL,
    ADD COLUMN IF NOT EXISTS ronda_revision INTEGER NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS validadores_observadores JSONB NOT NULL DEFAULT '[]'::jsonb;

COMMENT ON COLUMN solicitud_cambio.id_usuario_observa IS 'UUID del validador que registró la observación más reciente.';
COMMENT ON COLUMN solicitud_cambio.fecha_observacion IS 'Fecha y hora de la observación más reciente.';
COMMENT ON COLUMN solicitud_cambio.id_usuario_subsana IS 'UUID del solicitante que atendió y reenvió la última subsanación.';
COMMENT ON COLUMN solicitud_cambio.fecha_subsanacion IS 'Fecha y hora de la última subsanación y reenvío.';
COMMENT ON COLUMN solicitud_cambio.respuesta_subsanacion IS 'Respuesta textual del solicitante frente a la observación.';
COMMENT ON COLUMN solicitud_cambio.documento_subsanacion_hash_sha256 IS 'Hash SHA-256 opcional del documento sustento presentado al subsanar.';
COMMENT ON COLUMN solicitud_cambio.motivo_resolucion IS 'Motivo de resolución definitiva (ej. rechazo final) separado del motivo de observación.';
COMMENT ON COLUMN solicitud_cambio.ronda_revision IS 'Número de ronda de revisión (inicia en 1 e incrementa al reenviar tras observación).';
COMMENT ON COLUMN solicitud_cambio.validadores_observadores IS 'Arreglo JSONB con todos los UUID de validadores que observaron la solicitud en rondas previas.';

ALTER TABLE solicitud_cambio
    DROP CONSTRAINT IF EXISTS chk_solicitud_ronda_positiva;

ALTER TABLE solicitud_cambio
    ADD CONSTRAINT chk_solicitud_ronda_positiva CHECK (ronda_revision >= 1);

ALTER TABLE solicitud_cambio
    DROP CONSTRAINT IF EXISTS chk_solicitud_subsanacion_hash;

ALTER TABLE solicitud_cambio
    ADD CONSTRAINT chk_solicitud_subsanacion_hash CHECK (
        documento_subsanacion_hash_sha256 IS NULL
        OR documento_subsanacion_hash_sha256 ~ '^[0-9a-fA-F]{64}$'
    );

ALTER TABLE solicitud_cambio
    DROP CONSTRAINT IF EXISTS chk_solicitud_cuatro_ojos;

ALTER TABLE solicitud_cambio
    ADD CONSTRAINT chk_solicitud_cuatro_ojos CHECK (
        estado_solicitud = 'PENDIENTE'
        OR (
            id_usuario_valida IS NOT NULL
            AND id_usuario_valida <> id_usuario_registra
            AND (id_usuario_subsana IS NULL OR id_usuario_valida <> id_usuario_subsana)
            AND (
                estado_solicitud <> 'APROBADA'
                OR NOT (validadores_observadores @> ('["' || id_usuario_valida::text || '"]')::jsonb)
            )
        )
    );
