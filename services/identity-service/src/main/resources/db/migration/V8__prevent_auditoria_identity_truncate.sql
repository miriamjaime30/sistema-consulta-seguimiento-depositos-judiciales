-- ═══════════════════════════════════════════════════════════════════════════
-- Flyway Migration: V8__prevent_auditoria_identity_truncate.sql
-- Microservicio: identity-service
-- Proyecto: SCS_CorteSuperiorJusticia
-- Corte Superior de Justicia de Ayacucho
-- ═══════════════════════════════════════════════════════════════════════════
-- Endurecimiento de inmutabilidad sobre auditoria_identity (AUD-F3, AC-01, RNF-05):
--   1. Reutiliza fn_prevent_auditoria_identity_mutation() actualizando su mensaje
--      sin modificar V7 ni los triggers existentes de UPDATE/DELETE.
--   2. Agrega trigger BEFORE TRUNCATE ... FOR EACH STATEMENT para bloquear
--      TRUNCATE incluso cuando se ejecute como propietario o por un rol
--      creado con posterioridad a V7/V8.
--   3. No concede privilegios adicionales a identity_app.
-- ═══════════════════════════════════════════════════════════════════════════

CREATE OR REPLACE FUNCTION fn_prevent_auditoria_identity_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'La tabla auditoria_identity es de solo inserción; las operaciones UPDATE, DELETE y TRUNCATE están prohibidas (AC-01, RNF-05).'
        USING ERRCODE = '42501';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_prevent_auditoria_identity_truncate ON auditoria_identity;
CREATE TRIGGER trg_prevent_auditoria_identity_truncate
    BEFORE TRUNCATE ON auditoria_identity
    FOR EACH STATEMENT
    EXECUTE FUNCTION fn_prevent_auditoria_identity_mutation();

REVOKE UPDATE, DELETE, TRUNCATE ON TABLE auditoria_identity FROM PUBLIC;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'identity_app') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE auditoria_identity FROM identity_app;
        REVOKE DELETE, TRUNCATE ON TABLE password_reset_token FROM identity_app;
    END IF;
END
$$;
