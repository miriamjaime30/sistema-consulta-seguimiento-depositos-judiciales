-- ═══════════════════════════════════════════════════════════════════════════
-- Flyway Migration: V9__add_beneficiary_linking_permission.sql
-- Microservicio: identity-service
-- Proyecto: SCS_CorteSuperiorJusticia
-- Corte Superior de Justicia de Ayacucho
-- ═══════════════════════════════════════════════════════════════════════════
-- Cierre de vinculación segura Beneficiario <-> Usuario (FASTTRACK-03-IMPLEMENT-02):
--   1. Incorpora el permiso granular BENEFICIARIO_VINCULAR_USUARIO (Módulo: JUDICIAL).
--   2. Asigna el permiso exclusivamente al rol PERSONAL_JUDICIAL, preservando
--      la segregación estricta frente a ADMINISTRADOR, PERSONAL_VALIDADOR y BENEFICIARIO.
-- ═══════════════════════════════════════════════════════════════════════════

INSERT INTO permiso (codigo_permiso, descripcion, modulo) VALUES
('BENEFICIARIO_VINCULAR_USUARIO', 'Permite vincular y corregir de forma auditada cuentas de usuario BENEFICIARIO con registros de beneficiario en judicial-service', 'JUDICIAL')
ON CONFLICT (codigo_permiso) DO NOTHING;

INSERT INTO rol_permiso (id_rol, id_permiso)
SELECT r.id_rol, p.id_permiso
FROM rol r, permiso p
WHERE r.nombre_rol = 'PERSONAL_JUDICIAL'
  AND p.codigo_permiso = 'BENEFICIARIO_VINCULAR_USUARIO'
ON CONFLICT (id_rol, id_permiso) DO NOTHING;
