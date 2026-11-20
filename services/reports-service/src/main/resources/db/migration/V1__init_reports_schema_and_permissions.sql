-- ====================================================================
-- SCS - Corte Superior de Justicia de Ayacucho
-- Sistema Web de Consulta y Seguimiento de Depósitos Judiciales
-- Microservicio: reports-service
-- Migración Flyway V1: Creación del esquema reports y gestión de roles
-- Base de datos: PostgreSQL 16
-- ====================================================================

-- 1. Verificación del contexto de ejecución y adopción del rol propietario
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_owner') THEN
        IF pg_has_role(CURRENT_USER, 'reports_owner', 'MEMBER') THEN
            EXECUTE 'SET ROLE reports_owner';
        END IF;
    END IF;
END
$$;

-- 2. Creación del esquema canónico del microservicio
CREATE SCHEMA IF NOT EXISTS reports;

-- 3. Asignación de propiedad a reports_owner si el rol existe
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_owner') THEN
        EXECUTE 'ALTER SCHEMA reports OWNER TO reports_owner';
    END IF;
END
$$;

-- 4. Revocación estricta de todos los privilegios a PUBLIC sobre el esquema
REVOKE ALL ON SCHEMA reports FROM PUBLIC;

-- 5. Concesión de USAGE controlado a reports_app (rol runtime)
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_app') THEN
        EXECUTE 'GRANT USAGE ON SCHEMA reports TO reports_app';
    END IF;
END
$$;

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
