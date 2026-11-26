-- ═════════════════════════════════════════════════════════════════════════════
-- V9: Endurecimiento de chk_solicitud_objetivo y prevención en base de datos
--     de solicitudes abiertas duplicadas para depósitos (TASK-JUD-DEP-03, H-CON-05).
--
-- Microservicio: judicial-service
-- Proyecto: SCS_CorteSuperiorJusticia
--
-- ESPECIFICACIÓN:
--   1. Reemplaza chk_solicitud_objetivo diferenciando coherentemente:
--      - REVOCACION_ASOCIACION: id_relacion NOT NULL, id_deposito NULL.
--      - ALTA_DEPOSITO: id_relacion NULL, id_expediente NOT NULL, y sin
--        id_deposito asignado antes de su aprobación.
--      - MODIFICACION_DEPOSITO / ANULACION_DEPOSITO: id_relacion NULL,
--        id_deposito NOT NULL.
--   2. Crea el índice único parcial uq_solicitud_deposito_abierta sobre
--      solicitud_cambio(id_deposito) para evitar solicitudes abiertas concurrentes
--      (PENDIENTE u OBSERVADA) de modificación y/o anulación sobre un mismo depósito.
--   3. Conserva intactos V1–V8, triggers de inmutabilidad y el comportamiento de
--      REVOCACION_ASOCIACION.
-- ═════════════════════════════════════════════════════════════════════════════

SET LOCAL lock_timeout = '5s';

-- ── 1. Reglas de coherencia de objetivo por TipoCambio ────────────────────────
ALTER TABLE public.solicitud_cambio
    DROP CONSTRAINT IF EXISTS chk_solicitud_objetivo;

ALTER TABLE public.solicitud_cambio
    ADD CONSTRAINT chk_solicitud_objetivo CHECK (
        (
            tipo_cambio = 'REVOCACION_ASOCIACION'
            AND id_relacion IS NOT NULL
            AND id_deposito IS NULL
        )
        OR (
            tipo_cambio = 'ALTA_DEPOSITO'
            AND id_relacion IS NULL
            AND id_expediente IS NOT NULL
            AND (estado_solicitud = 'APROBADA' OR id_deposito IS NULL)
        )
        OR (
            tipo_cambio IN ('MODIFICACION_DEPOSITO', 'ANULACION_DEPOSITO')
            AND id_relacion IS NULL
            AND id_deposito IS NOT NULL
        )
    );

-- ── 2. Unicidad parcial de solicitudes abiertas de modificación / anulación ───
CREATE UNIQUE INDEX IF NOT EXISTS uq_solicitud_deposito_abierta
    ON public.solicitud_cambio (id_deposito)
    WHERE id_deposito IS NOT NULL
      AND tipo_cambio IN ('MODIFICACION_DEPOSITO', 'ANULACION_DEPOSITO')
      AND estado_solicitud IN ('PENDIENTE', 'OBSERVADA');
