-- ═════════════════════════════════════════════════════════════════════════════
-- V10: Endurecimiento de chk_solicitud_objetivo para exigir id_deposito no nulo
--      cuando ALTA_DEPOSITO alcanza estado APROBADA (TASK-JUD-DEP-04).
--
-- Microservicio: judicial-service
-- Proyecto: SCS_CorteSuperiorJusticia
--
-- ESPECIFICACIÓN:
--   1. Verifica defensivamente que no existan filas ALTA_DEPOSITO incompatibles
--      (APROBADA con id_deposito NULL o no aprobada con id_deposito NOT NULL).
--   2. Reemplaza chk_solicitud_objetivo exigiendo en ALTA_DEPOSITO:
--      - estado_solicitud = 'APROBADA'  => id_deposito IS NOT NULL
--      - estado_solicitud <> 'APROBADA' => id_deposito IS NULL
--   3. Conserva intactas las reglas de REVOCACION_ASOCIACION, MODIFICACION_DEPOSITO,
--      ANULACION_DEPOSITO y todos los índices y triggers de V1–V9.
-- ═════════════════════════════════════════════════════════════════════════════

SET LOCAL lock_timeout = '5s';

DO $$
DECLARE
    v_incompatibles INT;
BEGIN
    SELECT COUNT(*)
    INTO v_incompatibles
    FROM public.solicitud_cambio
    WHERE tipo_cambio = 'ALTA_DEPOSITO'
      AND (
          id_relacion IS NOT NULL
          OR id_expediente IS NULL
          OR (estado_solicitud = 'APROBADA' AND id_deposito IS NULL)
          OR (estado_solicitud <> 'APROBADA' AND id_deposito IS NOT NULL)
      );

    IF v_incompatibles > 0 THEN
        RAISE EXCEPTION 'Abortando migración V10: existen % fila(s) ALTA_DEPOSITO incompatibles en public.solicitud_cambio', v_incompatibles;
    END IF;
END
$$;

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
            AND (
                (estado_solicitud = 'APROBADA' AND id_deposito IS NOT NULL)
                OR (estado_solicitud <> 'APROBADA' AND id_deposito IS NULL)
            )
        )
        OR (
            tipo_cambio IN ('MODIFICACION_DEPOSITO', 'ANULACION_DEPOSITO')
            AND id_relacion IS NULL
            AND id_deposito IS NOT NULL
        )
    );
