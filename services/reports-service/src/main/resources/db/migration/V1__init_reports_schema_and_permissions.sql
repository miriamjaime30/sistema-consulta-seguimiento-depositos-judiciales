-- ====================================================================
-- SCS - Corte Superior de Justicia de Ayacucho
-- Sistema Web de Consulta y Seguimiento de Depósitos Judiciales
-- Microservicio: reports-service
-- Migración Flyway V1: Creación del esquema reports y gestión de roles
-- Base de datos: PostgreSQL 16
-- ====================================================================

-- 1. Verificación obligatoria de roles requeridos y adopción de reports_owner
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_owner') THEN
        RAISE EXCEPTION 'El rol obligatorio reports_owner no existe. Aprovisione los roles de infraestructura antes de ejecutar Flyway.'
            USING ERRCODE = '02000';
    END IF;

    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_app') THEN
        RAISE EXCEPTION 'El rol obligatorio reports_app no existe. Aprovisione los roles de infraestructura antes de ejecutar Flyway.'
            USING ERRCODE = '02000';
    END IF;

    IF NOT pg_has_role(CURRENT_USER, 'reports_owner', 'MEMBER') THEN
        RAISE EXCEPTION 'El usuario actual % no es miembro del rol reports_owner y no puede ejecutar las migraciones como propietario.', CURRENT_USER
            USING ERRCODE = '42501';
    END IF;

    EXECUTE 'SET ROLE reports_owner';
END
$$;

-- 2. Creación del esquema canónico del microservicio
CREATE SCHEMA IF NOT EXISTS reports;

-- 3. Asignación de propiedad a reports_owner
ALTER SCHEMA reports OWNER TO reports_owner;

-- 4. Revocación estricta de todos los privilegios a PUBLIC sobre el esquema
REVOKE ALL ON SCHEMA reports FROM PUBLIC;

-- 5. Concesión de USAGE controlado a reports_app (rol runtime)
GRANT USAGE ON SCHEMA reports TO reports_app;

-- 6. Endurecimiento preventivo: revocar EXECUTE sobre rutinas futuras a PUBLIC
ALTER DEFAULT PRIVILEGES IN SCHEMA reports REVOKE EXECUTE ON ROUTINES FROM PUBLIC;

-- 7. Restauración del rol de sesión si fue modificado
DO $$
BEGIN
    IF CURRENT_USER = 'reports_owner' THEN
        RESET ROLE;
    END IF;
END
$$;
