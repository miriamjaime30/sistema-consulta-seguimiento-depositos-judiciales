-- ═══════════════════════════════════════════════════════════════════
-- Flyway Migration: V5__add_association_revocation_permissions.sql
-- Microservicio: identity-service
-- Proyecto: SCS_CorteSuperiorJusticia
-- Corte Superior de Justicia de Ayacucho
-- ═══════════════════════════════════════════════════════════════════
-- TASK-RBAC-04 §3 — Revocación de asociaciones mediante cuatro ojos:
--   1. Incorpora las authorities granulares al catálogo oficial:
--      - ASOCIACION_CONSULTAR         (Módulo: JUDICIAL)
--      - ASOCIACION_REVOCAR_SOLICITAR (Módulo: JUDICIAL)
--      - ASOCIACION_REVOCAR_VALIDAR   (Módulo: JUDICIAL)
--   2. Asignación estricta en rol_permiso (separación de funciones):
--      - PERSONAL_JUDICIAL  -> ASOCIACION_CONSULTAR, ASOCIACION_REVOCAR_SOLICITAR
--      - PERSONAL_VALIDADOR -> ASOCIACION_CONSULTAR, ASOCIACION_REVOCAR_VALIDAR
--      - ADMINISTRADOR      -> Ninguna de las tres
-- ═══════════════════════════════════════════════════════════════════

-- ── 1. Inserción idempotente en el catálogo permiso ─────────────────
INSERT INTO permiso (codigo_permiso, descripcion, modulo) VALUES
('ASOCIACION_CONSULTAR', 'Permite consultar asociaciones entre beneficiarios y expedientes judiciales', 'JUDICIAL'),
('ASOCIACION_REVOCAR_SOLICITAR', 'Permite solicitar la revocación de una asociación beneficiario-expediente mediante cuatro ojos', 'JUDICIAL'),
('ASOCIACION_REVOCAR_VALIDAR', 'Permite validar, observar o rechazar solicitudes de revocación de asociaciones en cuatro ojos', 'JUDICIAL')
ON CONFLICT (codigo_permiso) DO NOTHING;

-- ── 2. Asignación a PERSONAL_JUDICIAL ───────────────────────────────
INSERT INTO rol_permiso (id_rol, id_permiso)
SELECT r.id_rol, p.id_permiso
FROM rol r, permiso p
WHERE r.nombre_rol = 'PERSONAL_JUDICIAL'
  AND p.codigo_permiso IN ('ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_SOLICITAR')
ON CONFLICT (id_rol, id_permiso) DO NOTHING;

-- ── 3. Asignación a PERSONAL_VALIDADOR ──────────────────────────────
INSERT INTO rol_permiso (id_rol, id_permiso)
SELECT r.id_rol, p.id_permiso
FROM rol r, permiso p
WHERE r.nombre_rol = 'PERSONAL_VALIDADOR'
  AND p.codigo_permiso IN ('ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_VALIDAR')
ON CONFLICT (id_rol, id_permiso) DO NOTHING;
