-- ═══════════════════════════════════════════════════════════════════
-- Flyway Migration: V4__seed_expediente_consultar_permission.sql
-- Microservicio: identity-service
-- Proyecto: SCS_CorteSuperiorJusticia
-- Corte Superior de Justicia de Ayacucho
-- ═══════════════════════════════════════════════════════════════════
-- Alineación RBAC granular (TASK-RBAC-02 §2.3):
--   1. Incorpora el permiso EXPEDIENTE_CONSULTAR (Módulo: EXPEDIENTES)
--      al catálogo oficial de permisos sin alterar V2 ni colisionar con V3.
--   2. Asigna EXPEDIENTE_CONSULTAR exclusivamente a los roles judiciales:
--      - PERSONAL_JUDICIAL
--      - PERSONAL_VALIDADOR
--   3. Mantiene estrictamente excluido al rol ADMINISTRADOR de las
--      consultas procesales de expedientes.
-- ═══════════════════════════════════════════════════════════════════

-- ── 1. Inserción del permiso EXPEDIENTE_CONSULTAR ──────────────────
INSERT INTO permiso (codigo_permiso, descripcion, modulo) VALUES
('EXPEDIENTE_CONSULTAR', 'Permite consultar expedientes judiciales por identificador o número oficial', 'EXPEDIENTES')
ON CONFLICT (codigo_permiso) DO NOTHING;

-- ── 2. Asignación a PERSONAL_JUDICIAL y PERSONAL_VALIDADOR ─────────
INSERT INTO rol_permiso (id_rol, id_permiso)
SELECT r.id_rol, p.id_permiso
FROM rol r, permiso p
WHERE r.nombre_rol IN ('PERSONAL_JUDICIAL', 'PERSONAL_VALIDADOR')
  AND p.codigo_permiso = 'EXPEDIENTE_CONSULTAR'
ON CONFLICT (id_rol, id_permiso) DO NOTHING;
