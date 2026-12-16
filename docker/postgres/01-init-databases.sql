-- ====================================================================
-- SCS - Corte Superior de Justicia de Ayacucho
-- Sistema Web de Consulta y Seguimiento de Depósitos Judiciales
-- Script de Inicialización de Bases de Datos y Roles Locales
-- Microservicios: Identity, Judicial, Reports, Notifications
-- Versión Endurecida (TASK-INFRA-02 / H-INFRA01-03 / TASK-INT-05)
-- ====================================================================

-- --------------------------------------------------------------------
-- 0. Required passwords from environment; no development defaults.
-- Compose validates non-empty values before starting PostgreSQL.
-- --------------------------------------------------------------------
\getenv IDENTITY_ADMIN_PASS IDENTITY_DB_ADMIN_PASSWORD
\if :{?IDENTITY_ADMIN_PASS}
\else
  -- Error SQL explícito: con ON_ERROR_STOP=1 (docker-entrypoint.sh) psql termina con código 3.
  DO $$ BEGIN RAISE EXCEPTION 'Required environment variable IDENTITY_DB_ADMIN_PASSWORD is missing.'; END $$;
\endif
\getenv IDENTITY_APP_PASS IDENTITY_DB_PASSWORD
\if :{?IDENTITY_APP_PASS}
\else
  -- Error SQL explícito: con ON_ERROR_STOP=1 (docker-entrypoint.sh) psql termina con código 3.
  DO $$ BEGIN RAISE EXCEPTION 'Required environment variable IDENTITY_DB_PASSWORD is missing.'; END $$;
\endif
\getenv JUDICIAL_ADMIN_PASS JUDICIAL_DB_ADMIN_PASSWORD
\if :{?JUDICIAL_ADMIN_PASS}
\else
  -- Error SQL explícito: con ON_ERROR_STOP=1 (docker-entrypoint.sh) psql termina con código 3.
  DO $$ BEGIN RAISE EXCEPTION 'Required environment variable JUDICIAL_DB_ADMIN_PASSWORD is missing.'; END $$;
\endif
\getenv JUDICIAL_APP_PASS JUDICIAL_DB_PASSWORD
\if :{?JUDICIAL_APP_PASS}
\else
  -- Error SQL explícito: con ON_ERROR_STOP=1 (docker-entrypoint.sh) psql termina con código 3.
  DO $$ BEGIN RAISE EXCEPTION 'Required environment variable JUDICIAL_DB_PASSWORD is missing.'; END $$;
\endif
\getenv REPORTS_ADMIN_PASS REPORTS_DB_ADMIN_PASSWORD
\if :{?REPORTS_ADMIN_PASS}
\else
  -- Error SQL explícito: con ON_ERROR_STOP=1 (docker-entrypoint.sh) psql termina con código 3.
  DO $$ BEGIN RAISE EXCEPTION 'Required environment variable REPORTS_DB_ADMIN_PASSWORD is missing.'; END $$;
\endif
\getenv REPORTS_MIGRATOR_PASS REPORTS_DB_MIGRATOR_PASSWORD
\if :{?REPORTS_MIGRATOR_PASS}
\else
  -- Error SQL explícito: con ON_ERROR_STOP=1 (docker-entrypoint.sh) psql termina con código 3.
  DO $$ BEGIN RAISE EXCEPTION 'Required environment variable REPORTS_DB_MIGRATOR_PASSWORD is missing.'; END $$;
\endif
\getenv REPORTS_APP_PASS REPORTS_DB_PASSWORD
\if :{?REPORTS_APP_PASS}
\else
  -- Error SQL explícito: con ON_ERROR_STOP=1 (docker-entrypoint.sh) psql termina con código 3.
  DO $$ BEGIN RAISE EXCEPTION 'Required environment variable REPORTS_DB_PASSWORD is missing.'; END $$;
\endif
\getenv NOTIFICATIONS_ADMIN_PASS NOTIFICATIONS_DB_ADMIN_PASSWORD
\if :{?NOTIFICATIONS_ADMIN_PASS}
\else
  -- Error SQL explícito: con ON_ERROR_STOP=1 (docker-entrypoint.sh) psql termina con código 3.
  DO $$ BEGIN RAISE EXCEPTION 'Required environment variable NOTIFICATIONS_DB_ADMIN_PASSWORD is missing.'; END $$;
\endif
\getenv NOTIFICATIONS_APP_PASS NOTIFICATIONS_DB_PASSWORD
\if :{?NOTIFICATIONS_APP_PASS}
\else
  -- Error SQL explícito: con ON_ERROR_STOP=1 (docker-entrypoint.sh) psql termina con código 3.
  DO $$ BEGIN RAISE EXCEPTION 'Required environment variable NOTIFICATIONS_DB_PASSWORD is missing.'; END $$;
\endif
-- --------------------------------------------------------------------
-- 1. Creación de Roles de Administración (DDL/Flyway) y Aplicación (DML)
-- Ningún rol posee superusuario ni CREATEDB (Principio de Mínimo Privilegio).
-- --------------------------------------------------------------------

-- Identity Service
SELECT format('CREATE ROLE identity_admin WITH LOGIN PASSWORD %L NOCREATEDB', :'IDENTITY_ADMIN_PASS')
WHERE NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'identity_admin')\gexec
SELECT format('ALTER ROLE identity_admin WITH PASSWORD %L NOCREATEDB', :'IDENTITY_ADMIN_PASS')
WHERE EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'identity_admin')\gexec

SELECT format('CREATE ROLE identity_app WITH LOGIN PASSWORD %L NOCREATEDB', :'IDENTITY_APP_PASS')
WHERE NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'identity_app')\gexec
SELECT format('ALTER ROLE identity_app WITH PASSWORD %L NOCREATEDB', :'IDENTITY_APP_PASS')
WHERE EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'identity_app')\gexec

-- Judicial Service
SELECT format('CREATE ROLE judicial_admin WITH LOGIN PASSWORD %L NOCREATEDB', :'JUDICIAL_ADMIN_PASS')
WHERE NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'judicial_admin')\gexec
SELECT format('ALTER ROLE judicial_admin WITH PASSWORD %L NOCREATEDB', :'JUDICIAL_ADMIN_PASS')
WHERE EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'judicial_admin')\gexec

SELECT format('CREATE ROLE judicial_app WITH LOGIN PASSWORD %L NOCREATEDB', :'JUDICIAL_APP_PASS')
WHERE NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'judicial_app')\gexec
SELECT format('ALTER ROLE judicial_app WITH PASSWORD %L NOCREATEDB', :'JUDICIAL_APP_PASS')
WHERE EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'judicial_app')\gexec

-- Reports Service: separación de roles (admin, owner, migrator, app)
SELECT format('CREATE ROLE reports_admin WITH LOGIN PASSWORD %L NOCREATEDB', :'REPORTS_ADMIN_PASS')
WHERE NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_admin')\gexec
SELECT format('ALTER ROLE reports_admin WITH PASSWORD %L NOCREATEDB', :'REPORTS_ADMIN_PASS')
WHERE EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_admin')\gexec

SELECT 'CREATE ROLE reports_owner NOLOGIN NOCREATEDB'
WHERE NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_owner')\gexec
SELECT 'ALTER ROLE reports_owner NOLOGIN NOCREATEDB'
WHERE EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_owner')\gexec

SELECT format('CREATE ROLE reports_migrator WITH LOGIN PASSWORD %L NOCREATEDB', :'REPORTS_MIGRATOR_PASS')
WHERE NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_migrator')\gexec
SELECT format('ALTER ROLE reports_migrator WITH PASSWORD %L NOCREATEDB', :'REPORTS_MIGRATOR_PASS')
WHERE EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_migrator')\gexec

SELECT format('CREATE ROLE reports_app WITH LOGIN PASSWORD %L NOCREATEDB', :'REPORTS_APP_PASS')
WHERE NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_app')\gexec
SELECT format('ALTER ROLE reports_app WITH PASSWORD %L NOCREATEDB', :'REPORTS_APP_PASS')
WHERE EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_app')\gexec

-- Concesión de membresía: reports_migrator adopta reports_owner para ejecutar Flyway V1-V8
GRANT reports_owner TO reports_migrator;

-- Notifications Service
SELECT format('CREATE ROLE notifications_admin WITH LOGIN PASSWORD %L NOCREATEDB', :'NOTIFICATIONS_ADMIN_PASS')
WHERE NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'notifications_admin')\gexec
SELECT format('ALTER ROLE notifications_admin WITH PASSWORD %L NOCREATEDB', :'NOTIFICATIONS_ADMIN_PASS')
WHERE EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'notifications_admin')\gexec

SELECT format('CREATE ROLE notifications_app WITH LOGIN PASSWORD %L NOCREATEDB', :'NOTIFICATIONS_APP_PASS')
WHERE NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'notifications_app')\gexec
SELECT format('ALTER ROLE notifications_app WITH PASSWORD %L NOCREATEDB', :'NOTIFICATIONS_APP_PASS')
WHERE EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'notifications_app')\gexec

-- --------------------------------------------------------------------
-- 2. Creación de Bases de Datos Lógicas con Propietarios Específicos
-- --------------------------------------------------------------------
SELECT 'CREATE DATABASE identity_db OWNER identity_admin'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'identity_db')\gexec

SELECT 'CREATE DATABASE judicial_db OWNER judicial_admin'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'judicial_db')\gexec

SELECT 'CREATE DATABASE reports_db OWNER reports_admin'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'reports_db')\gexec

SELECT 'CREATE DATABASE notifications_db OWNER notifications_admin'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'notifications_db')\gexec

-- --------------------------------------------------------------------
-- 3. Aislamiento Estricto de Conexión a Nivel de Base de Datos
-- Revocación de CONNECT a PUBLIC para evitar conexiones cruzadas entre servicios.
-- --------------------------------------------------------------------
REVOKE CONNECT ON DATABASE identity_db FROM PUBLIC;
GRANT CONNECT ON DATABASE identity_db TO identity_admin;
GRANT CONNECT ON DATABASE identity_db TO identity_app;

REVOKE CONNECT ON DATABASE judicial_db FROM PUBLIC;
GRANT CONNECT ON DATABASE judicial_db TO judicial_admin;
GRANT CONNECT ON DATABASE judicial_db TO judicial_app;

REVOKE CONNECT ON DATABASE reports_db FROM PUBLIC;
GRANT CONNECT ON DATABASE reports_db TO reports_admin;
GRANT CONNECT, CREATE ON DATABASE reports_db TO reports_owner;
GRANT CONNECT, CREATE ON DATABASE reports_db TO reports_migrator;
GRANT CONNECT ON DATABASE reports_db TO reports_app;

REVOKE CONNECT ON DATABASE notifications_db FROM PUBLIC;
GRANT CONNECT ON DATABASE notifications_db TO notifications_admin;
GRANT CONNECT ON DATABASE notifications_db TO notifications_app;

-- --------------------------------------------------------------------
-- 4. Configuración de Esquema y Privilegios: identity_db
-- --------------------------------------------------------------------
\connect identity_db

GRANT ALL PRIVILEGES ON DATABASE identity_db TO identity_admin;
GRANT ALL PRIVILEGES ON SCHEMA public TO identity_admin;

GRANT USAGE ON SCHEMA public TO identity_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO identity_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO identity_app;

ALTER DEFAULT PRIVILEGES FOR ROLE identity_admin IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO identity_app;
ALTER DEFAULT PRIVILEGES FOR ROLE identity_admin IN SCHEMA public
    GRANT USAGE, SELECT ON SEQUENCES TO identity_app;

-- --------------------------------------------------------------------
-- 5. Configuración de Esquema y Privilegios: judicial_db
-- --------------------------------------------------------------------
\connect judicial_db

GRANT ALL PRIVILEGES ON DATABASE judicial_db TO judicial_admin;
GRANT ALL PRIVILEGES ON SCHEMA public TO judicial_admin;

GRANT USAGE ON SCHEMA public TO judicial_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO judicial_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO judicial_app;

ALTER DEFAULT PRIVILEGES FOR ROLE judicial_admin IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO judicial_app;
ALTER DEFAULT PRIVILEGES FOR ROLE judicial_admin IN SCHEMA public
    GRANT USAGE, SELECT ON SEQUENCES TO judicial_app;

-- --------------------------------------------------------------------
-- 6. Configuración de Esquema y Privilegios: reports_db
-- Separación de Roles: reports_owner (DDL/objetos), reports_migrator (Flyway),
-- reports_app (Runtime / Mínimo Privilegio vía funciones SECURITY DEFINER).
-- --------------------------------------------------------------------
\connect reports_db

-- Privilegios administrativos sobre la base de datos
GRANT ALL PRIVILEGES ON DATABASE reports_db TO reports_admin;

-- Creación del esquema canónico reports y asignación de propiedad a reports_owner
CREATE SCHEMA IF NOT EXISTS reports AUTHORIZATION reports_owner;

-- Permisos sobre el esquema reports para propietario, migrador y runtime
GRANT ALL PRIVILEGES ON SCHEMA reports TO reports_owner;
GRANT USAGE, CREATE ON SCHEMA reports TO reports_migrator;
GRANT USAGE ON SCHEMA reports TO reports_app;

-- Revocación estricta de privilegios sobre el esquema public en reports_db
REVOKE ALL ON SCHEMA public FROM PUBLIC;
REVOKE ALL ON SCHEMA public FROM reports_app;
GRANT ALL PRIVILEGES ON SCHEMA public TO reports_admin;

-- --------------------------------------------------------------------
-- 7. Configuración de Esquema y Privilegios: notifications_db
-- --------------------------------------------------------------------
\connect notifications_db

GRANT ALL PRIVILEGES ON DATABASE notifications_db TO notifications_admin;
GRANT ALL PRIVILEGES ON SCHEMA public TO notifications_admin;

GRANT USAGE ON SCHEMA public TO notifications_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO notifications_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO notifications_app;

ALTER DEFAULT PRIVILEGES FOR ROLE notifications_admin IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO notifications_app;
ALTER DEFAULT PRIVILEGES FOR ROLE notifications_admin IN SCHEMA public
    GRANT USAGE, SELECT ON SEQUENCES TO notifications_app;
