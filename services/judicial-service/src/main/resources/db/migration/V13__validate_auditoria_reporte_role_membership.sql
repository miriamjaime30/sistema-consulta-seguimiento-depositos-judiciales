-- The runtime role may insert audit events, but must not be able to assume
-- another PostgreSQL role and thereby acquire additional privileges.
DO $$
DECLARE
    app_role_oid OID;
    app_is_superuser BOOLEAN;
    assumable_role TEXT;
BEGIN
    SELECT oid, rolsuper
      INTO app_role_oid, app_is_superuser
      FROM pg_roles
     WHERE rolname = 'judicial_app';

    IF app_role_oid IS NULL THEN
        RAISE EXCEPTION 'V13 precondition failed: runtime role judicial_app does not exist';
    END IF;

    IF app_is_superuser THEN
        RAISE EXCEPTION 'V13 security precondition failed: judicial_app must not be a superuser';
    END IF;

    -- PostgreSQL 16's SET membership check includes transitive membership paths
    -- and respects each membership's SET option. Privileges inherited without
    -- SET are independently checked by V12's effective table/column checks.
    SELECT role.rolname
      INTO assumable_role
      FROM pg_roles role
     WHERE role.oid <> app_role_oid
       AND pg_has_role(app_role_oid, role.oid, 'SET')
     ORDER BY role.rolname
     LIMIT 1;

    IF assumable_role IS NOT NULL THEN
        RAISE EXCEPTION 'V13 security precondition failed: judicial_app can SET ROLE to %, remove the membership path',
            assumable_role;
    END IF;
END $$;
