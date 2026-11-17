-- ═══════════════════════════════════════════════════════════════════
-- Flyway Migration: V1__init_identity_schema.sql
-- Microservicio: identity-service
-- Proyecto: SCS_CorteSuperiorJusticia
-- Corte Superior de Justicia de Ayacucho
-- ═══════════════════════════════════════════════════════════════════
-- Esquema canónico de 7 tablas físicas (5 funcionales + 2 técnicas):
--   1. usuario              (Funcional 1/5 - Nombres canónicos, UUID por DT-09, sin tipo_usuario por DT-13)
--   2. rol                  (Funcional 2/5 - Catálogo de roles RBAC)
--   3. permiso              (Funcional 3/5 - Catálogo de permisos granulares)
--   4. usuario_rol          (Funcional 4/5 - Asignación M:N usuario-rol)
--   5. rol_permiso          (Funcional 5/5 - Asignación M:N rol-permiso)
--   6. refresh_token        (Técnica 1/2   - Persistencia primaria de sesiones y rotación DT-07)
--   7. auditoria_identity   (Técnica 2/2   - Auditoría local inmutable AC-01)
-- ═══════════════════════════════════════════════════════════════════

-- Habilitar extensión pgcrypto para gen_random_uuid() si el motor es PostgreSQL anterior a v13
CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ── 1. Tabla: usuario ──────────────────────────────────────────────
-- Nombres canónicos del diccionario original: nombres, apellidos, username, correo, password_hash, estado.
-- Sin DNI (el personal judicial no requiere DNI; este corresponde al beneficiario en judicial-service).
-- Sin columnas intentos_fallidos ni bloqueado_hasta (protección de fuerza bruta gestionada en Redis, OBS-04).
-- Sin tipo_usuario (control de acceso canalizado exclusivamente por roles RBAC, DT-13).
CREATE TABLE usuario (
    id_usuario UUID DEFAULT gen_random_uuid() PRIMARY KEY,
    nombres VARCHAR(100) NOT NULL,
    apellidos VARCHAR(100) NOT NULL,
    username VARCHAR(50) NOT NULL UNIQUE,
    correo VARCHAR(150) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    estado BOOLEAN NOT NULL DEFAULT TRUE,
    creado_en TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    actualizado_en TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_usuario_username ON usuario (username);
CREATE INDEX idx_usuario_correo ON usuario (correo);

COMMENT ON TABLE usuario IS 'Usuarios internos del sistema judicial (personal judicial, validadores, administradores).';
COMMENT ON COLUMN usuario.id_usuario IS 'Identificador único UUID de usuario compartido entre microservicios (DT-09).';
COMMENT ON COLUMN usuario.username IS 'Nombre de usuario único para autenticación.';
COMMENT ON COLUMN usuario.correo IS 'Correo electrónico obligatorio y único (DT-04).';
COMMENT ON COLUMN usuario.password_hash IS 'Hash criptográfico de contraseña generado exclusivamente con Argon2id (DT-06).';
COMMENT ON COLUMN usuario.estado IS 'Estado activo (TRUE) o inactivo/baja lógica (FALSE).';

-- ── 2. Tabla: rol ──────────────────────────────────────────────────
CREATE TABLE rol (
    id_rol SERIAL PRIMARY KEY,
    nombre_rol VARCHAR(50) NOT NULL UNIQUE,
    descripcion VARCHAR(255),
    creado_en TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

COMMENT ON TABLE rol IS 'Catálogo institucional de roles del sistema de depósitos judiciales (RBAC, DT-13).';

-- ── 3. Tabla: permiso ──────────────────────────────────────────────
CREATE TABLE permiso (
    id_permiso SERIAL PRIMARY KEY,
    codigo_permiso VARCHAR(100) NOT NULL UNIQUE,
    descripcion VARCHAR(255),
    modulo VARCHAR(50) NOT NULL
);

COMMENT ON TABLE permiso IS 'Catálogo de permisos granulares por módulo funcional.';

-- ── 4. Tabla: usuario_rol ──────────────────────────────────────────
CREATE TABLE usuario_rol (
    id_usuario UUID NOT NULL REFERENCES usuario(id_usuario) ON DELETE CASCADE,
    id_rol INT NOT NULL REFERENCES rol(id_rol) ON DELETE CASCADE,
    fecha_asignacion TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    asignado_por UUID,
    PRIMARY KEY (id_usuario, id_rol)
);

CREATE INDEX idx_usuario_rol_rol ON usuario_rol (id_rol);

COMMENT ON TABLE usuario_rol IS 'Asignación de roles a usuarios internos.';

-- ── 5. Tabla: rol_permiso ──────────────────────────────────────────
CREATE TABLE rol_permiso (
    id_rol INT NOT NULL REFERENCES rol(id_rol) ON DELETE CASCADE,
    id_permiso INT NOT NULL REFERENCES permiso(id_permiso) ON DELETE CASCADE,
    PRIMARY KEY (id_rol, id_permiso)
);

CREATE INDEX idx_rol_permiso_permiso ON rol_permiso (id_permiso);

COMMENT ON TABLE rol_permiso IS 'Asignación de permisos granulares a cada rol.';

-- ── 6. Tabla: refresh_token ────────────────────────────────────────
-- Fuente de persistencia primaria y duradera de sesiones y rotación (DT-07).
CREATE TABLE refresh_token (
    id_refresh_token UUID DEFAULT gen_random_uuid() PRIMARY KEY,
    id_usuario UUID NOT NULL REFERENCES usuario(id_usuario) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    expira_en TIMESTAMPTZ NOT NULL,
    revocado BOOLEAN NOT NULL DEFAULT FALSE,
    reemplazado_por UUID,
    creado_por_ip VARCHAR(45),
    user_agent VARCHAR(255),
    creado_en TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_refresh_token_hash ON refresh_token (token_hash);
CREATE INDEX idx_refresh_token_usuario ON refresh_token (id_usuario);

COMMENT ON TABLE refresh_token IS 'Almacén persistente primario relacional de tokens de refresco y control de rotación (DT-07).';
COMMENT ON COLUMN refresh_token.token_hash IS 'Hash SHA-256 (64 hex) del token de refresco presentado.';
COMMENT ON COLUMN refresh_token.revocado IS 'Bandera de revocación; permite detectar reúso de tokens comprometidos.';

-- ── 7. Tabla: auditoria_identity ───────────────────────────────────
-- Tabla técnica de auditoría propia de identity-service protegida por privilegios DML (AC-01).
CREATE TABLE auditoria_identity (
    id_auditoria BIGSERIAL PRIMARY KEY,
    id_usuario_operacion UUID,
    nombre_usuario_operacion VARCHAR(50),
    operacion VARCHAR(30) NOT NULL,
    entidad VARCHAR(60) NOT NULL,
    id_entidad TEXT,
    detalles JSONB,
    direccion_ip VARCHAR(45),
    fecha_operacion TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_auditoria_identity_fecha ON auditoria_identity (fecha_operacion);
CREATE INDEX idx_auditoria_identity_usuario ON auditoria_identity (id_usuario_operacion);

COMMENT ON TABLE auditoria_identity IS 'Auditoría local inmutable de operaciones de seguridad de identity-service (AC-01).';
COMMENT ON COLUMN auditoria_identity.detalles IS 'Información estructurada JSONB del evento; prohibido almacenar contraseñas, hashes o secretos.';
