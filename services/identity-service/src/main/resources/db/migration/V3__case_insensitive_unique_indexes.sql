-- ═══════════════════════════════════════════════════════════════════════════
-- Flyway Migration: V3__case_insensitive_unique_indexes.sql
-- Microservicio: identity-service
-- Proyecto: SCS_CorteSuperiorJusticia
-- Corte Superior de Justicia de Ayacucho
-- ═══════════════════════════════════════════════════════════════════════════
-- Mitigación de H-ID11-04 (TASK-ID-15):
-- Garantizar unicidad e indexación funcional insensible a mayúsculas
-- sobre 'username' y 'correo' en la tabla 'usuario'.
-- ═══════════════════════════════════════════════════════════════════════════

-- 1. Normalización de datos existentes (si los hubiera)
UPDATE usuario
SET username = LOWER(TRIM(username)),
    correo = LOWER(TRIM(correo));

-- 2. Creación de índices únicos funcionales en minúsculas
CREATE UNIQUE INDEX IF NOT EXISTS uq_usuario_username_lower ON usuario (LOWER(username));
CREATE UNIQUE INDEX IF NOT EXISTS uq_usuario_correo_lower ON usuario (LOWER(correo));

COMMENT ON INDEX uq_usuario_username_lower IS 'Garantiza unicidad insensible a mayúsculas para username (H-ID11-04).';
COMMENT ON INDEX uq_usuario_correo_lower IS 'Garantiza unicidad insensible a mayúsculas para correo (H-ID11-04, DT-04).';
