-- ═══════════════════════════════════════════════════════════════════════════
-- Flyway Migration: V7__harden_auditoria_immutability_and_add_password_reset_token.sql
-- Microservicio: identity-service
-- Proyecto: SCS_CorteSuperiorJusticia
-- Corte Superior de Justicia de Ayacucho
-- ═══════════════════════════════════════════════════════════════════════════
-- Endurecimiento de auditoría inmutable (AC-01, RF-38, RF-40, RNF-05) y soporte
-- persistente para recuperación segura de credenciales (RF-04):
--   1. Trigger PostgreSQL BEFORE UPDATE OR DELETE sobre auditoria_identity.
--   2. Revocación explícita de UPDATE, DELETE y TRUNCATE sobre auditoria_identity
--      para el rol de runtime identity_app (cuando el rol exista en la instancia).
--   3. Índices compuestos para consulta administrativa paginada (RF-40).
--   4. Tabla password_reset_token con almacenamiento exclusivo de hash SHA-256.
-- ═══════════════════════════════════════════════════════════════════════════

-- ── 1. Protección append-only en BD sobre auditoria_identity ───────────────
CREATE OR REPLACE FUNCTION fn_prevent_auditoria_identity_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'La tabla auditoria_identity es de solo inserción; las operaciones UPDATE y DELETE están prohibidas (AC-01, RNF-05).'
        USING ERRCODE = '42501';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_prevent_auditoria_identity_mutation ON auditoria_identity;
CREATE TRIGGER trg_prevent_auditoria_identity_mutation
    BEFORE UPDATE OR DELETE ON auditoria_identity
    FOR EACH ROW
    EXECUTE FUNCTION fn_prevent_auditoria_identity_mutation();

-- ── 2. Índices de consulta administrativa de auditoría (RF-40) ─────────────
CREATE INDEX IF NOT EXISTS idx_auditoria_identity_operacion_fecha
    ON auditoria_identity (operacion, fecha_operacion DESC);

CREATE INDEX IF NOT EXISTS idx_auditoria_identity_entidad_id_fecha
    ON auditoria_identity (entidad, id_entidad, fecha_operacion DESC);

-- ── 3. Tabla técnica password_reset_token (RF-04) ──────────────────────────
CREATE TABLE IF NOT EXISTS password_reset_token (
    id_reset_token UUID DEFAULT gen_random_uuid() PRIMARY KEY,
    id_usuario     UUID NOT NULL REFERENCES usuario(id_usuario) ON DELETE CASCADE,
    token_hash     VARCHAR(64) NOT NULL UNIQUE,
    expira_en      TIMESTAMPTZ NOT NULL,
    usado          BOOLEAN NOT NULL DEFAULT FALSE,
    revocado       BOOLEAN NOT NULL DEFAULT FALSE,
    ip_solicitud   VARCHAR(45),
    creado_en      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    usado_en       TIMESTAMPTZ NULL
);

CREATE INDEX IF NOT EXISTS idx_password_reset_token_usuario_activo
    ON password_reset_token (id_usuario)
    WHERE usado = FALSE AND revocado = FALSE;

COMMENT ON TABLE password_reset_token IS 'Almacén persistente de hashes SHA-256 de tokens de recuperación de un solo uso (RF-04).';
COMMENT ON COLUMN password_reset_token.token_hash IS 'Hash SHA-256 (64 hex) del token aleatorio de recuperación; jamás se almacena el token plano.';

-- ── 4. Principio de mínimo privilegio para rol runtime identity_app ────────
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'identity_app') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE auditoria_identity FROM identity_app;
        GRANT SELECT, INSERT ON TABLE auditoria_identity TO identity_app;
        GRANT USAGE, SELECT ON SEQUENCE auditoria_identity_id_auditoria_seq TO identity_app;

        REVOKE DELETE, TRUNCATE ON TABLE password_reset_token FROM identity_app;
        GRANT SELECT, INSERT, UPDATE ON TABLE password_reset_token TO identity_app;
    END IF;
END
$$;
