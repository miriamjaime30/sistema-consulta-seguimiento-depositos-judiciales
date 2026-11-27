-- Strengthen the report audit trail without changing V11 or other table grants.

DO $$
DECLARE
    app_role_exists BOOLEAN;
    app_role_is_superuser BOOLEAN;
    table_owner TEXT;
BEGIN
    IF to_regclass('public.auditoria_reporte_descarga') IS NULL THEN
        RAISE EXCEPTION 'V12 precondition failed: public.auditoria_reporte_descarga does not exist';
    END IF;

    SELECT pg_get_userbyid(c.relowner)
      INTO table_owner
      FROM pg_class c
     WHERE c.oid = 'public.auditoria_reporte_descarga'::regclass;

    IF table_owner = 'judicial_app' THEN
        RAISE EXCEPTION 'V12 precondition failed: judicial_app must not own auditoria_reporte_descarga';
    END IF;

    SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'judicial_app')
      INTO app_role_exists;

    IF NOT app_role_exists THEN
        SELECT r.rolsuper INTO app_role_is_superuser
          FROM pg_roles r WHERE r.rolname = current_user;

        -- Existing Testcontainers suites use an isolated superuser as both
        -- datasource and Flyway user. Production Flyway runs as judicial_admin,
        -- a non-superuser, and must have the configured runtime role present.
        IF COALESCE(app_role_is_superuser, FALSE) THEN
            RAISE NOTICE 'V12: judicial_app absent in isolated superuser test database; role grants skipped';
        ELSE
            RAISE EXCEPTION 'V12 precondition failed: runtime role judicial_app does not exist';
        END IF;
    ELSE
        -- The bootstrap grants broad DML on public tables. Narrow only this
        -- audit table; do not alter schema-wide or other-service privileges.
        REVOKE ALL PRIVILEGES ON TABLE public.auditoria_reporte_descarga FROM PUBLIC;
        REVOKE ALL PRIVILEGES ON TABLE public.auditoria_reporte_descarga FROM judicial_app;
        GRANT INSERT ON TABLE public.auditoria_reporte_descarga TO judicial_app;

        IF has_table_privilege('judicial_app', 'public.auditoria_reporte_descarga', 'SELECT')
           OR has_table_privilege('judicial_app', 'public.auditoria_reporte_descarga', 'UPDATE')
           OR has_table_privilege('judicial_app', 'public.auditoria_reporte_descarga', 'DELETE')
           OR has_table_privilege('judicial_app', 'public.auditoria_reporte_descarga', 'TRUNCATE')
           OR has_table_privilege('judicial_app', 'public.auditoria_reporte_descarga', 'REFERENCES')
           OR has_table_privilege('judicial_app', 'public.auditoria_reporte_descarga', 'TRIGGER')
           OR NOT has_table_privilege('judicial_app', 'public.auditoria_reporte_descarga', 'INSERT') THEN
            RAISE EXCEPTION 'V12 security precondition failed: judicial_app effective privileges are not INSERT-only on auditoria_reporte_descarga';
        END IF;
    END IF;
END $$;

CREATE OR REPLACE FUNCTION fn_prevent_auditoria_reporte_truncate()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'TRUNCATE is forbidden on auditoria_reporte_descarga';
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE TRIGGER trg_prevent_auditoria_reporte_truncate
BEFORE TRUNCATE ON auditoria_reporte_descarga
FOR EACH STATEMENT
EXECUTE FUNCTION fn_prevent_auditoria_reporte_truncate();

-- Failed generations have no completed PDF digest. Preserve the required hash
-- for successful and no-data PDFs while allowing a null hash for an error row.
ALTER TABLE auditoria_reporte_descarga
    ALTER COLUMN sha256_hash DROP NOT NULL;

ALTER TABLE auditoria_reporte_descarga
    ADD CONSTRAINT ck_auditoria_reporte_sha256_format
    CHECK (sha256_hash IS NULL OR sha256_hash ~ '^[0-9a-f]{64}$');
