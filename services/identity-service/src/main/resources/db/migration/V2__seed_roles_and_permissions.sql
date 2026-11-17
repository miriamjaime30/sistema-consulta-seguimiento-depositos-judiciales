-- ═══════════════════════════════════════════════════════════════════
-- Flyway Migration: V2__seed_roles_and_permissions.sql
-- Microservicio: identity-service
-- Proyecto: SCS_CorteSuperiorJusticia
-- Corte Superior de Justicia de Ayacucho
-- ═══════════════════════════════════════════════════════════════════
-- Datos iniciales (Seed Data) correspondientes a TASK-ID-04:
--   1. Catálogo canónico de Roles (CA-05.1):
--      - ADMINISTRADOR
--      - PERSONAL_JUDICIAL
--      - PERSONAL_VALIDADOR
--   2. Catálogo canónico de Permisos granulares (CA-05.2):
--      - USUARIO_CREAR       (Módulo: IDENTIDAD)
--      - USUARIO_MODIFICAR   (Módulo: IDENTIDAD)
--      - DEPOSITO_REGISTRAR  (Módulo: JUDICIAL)
--      - DEPOSITO_VALIDAR    (Módulo: JUDICIAL)
--      - REPORTE_CONSULTAR   (Módulo: REPORTES)
--   3. Matriz de asignaciones en rol_permiso (CA-05.2, RN-SEC-03)
-- ═══════════════════════════════════════════════════════════════════

-- ── 1. Inserción de Roles Predeterminados (CA-05.1) ────────────────
INSERT INTO rol (nombre_rol, descripcion) VALUES
('ADMINISTRADOR', 'Gestión integral de usuarios internos, roles y permisos del sistema judicial'),
('PERSONAL_JUDICIAL', 'Registro y actualización de beneficiarios, expedientes y depósitos judiciales'),
('PERSONAL_VALIDADOR', 'Revisión, verificación, aprobación o rechazo de modificaciones y publicación')
ON CONFLICT (nombre_rol) DO NOTHING;

-- ── 2. Inserción de Permisos Granulares (CA-05.2) ──────────────────
INSERT INTO permiso (codigo_permiso, descripcion, modulo) VALUES
('USUARIO_CREAR', 'Permite registrar nuevos usuarios internos en el sistema judicial', 'IDENTIDAD'),
('USUARIO_MODIFICAR', 'Permite modificar datos de usuarios internos en el sistema judicial', 'IDENTIDAD'),
('DEPOSITO_REGISTRAR', 'Permite registrar depósitos judiciales y solicitar modificaciones de datos', 'JUDICIAL'),
('DEPOSITO_VALIDAR', 'Permite revisar, verificar y validar modificaciones de depósitos judiciales para su publicación', 'JUDICIAL'),
('REPORTE_CONSULTAR', 'Permite consultar y generar reportes informativos de depósitos judiciales', 'REPORTES')
ON CONFLICT (codigo_permiso) DO NOTHING;

-- ── 3. Asignación de Permisos a Roles en rol_permiso (CA-05.2) ─────

-- A. Rol ADMINISTRADOR: gestión de usuarios internos
INSERT INTO rol_permiso (id_rol, id_permiso)
SELECT r.id_rol, p.id_permiso
FROM rol r, permiso p
WHERE r.nombre_rol = 'ADMINISTRADOR'
  AND p.codigo_permiso IN ('USUARIO_CREAR', 'USUARIO_MODIFICAR')
ON CONFLICT (id_rol, id_permiso) DO NOTHING;

-- B. Rol PERSONAL_JUDICIAL: registro de depósitos y consulta de reportes
INSERT INTO rol_permiso (id_rol, id_permiso)
SELECT r.id_rol, p.id_permiso
FROM rol r, permiso p
WHERE r.nombre_rol = 'PERSONAL_JUDICIAL'
  AND p.codigo_permiso IN ('DEPOSITO_REGISTRAR', 'REPORTE_CONSULTAR')
ON CONFLICT (id_rol, id_permiso) DO NOTHING;

-- C. Rol PERSONAL_VALIDADOR: validación de depósitos y consulta de reportes
INSERT INTO rol_permiso (id_rol, id_permiso)
SELECT r.id_rol, p.id_permiso
FROM rol r, permiso p
WHERE r.nombre_rol = 'PERSONAL_VALIDADOR'
  AND p.codigo_permiso IN ('DEPOSITO_VALIDAR', 'REPORTE_CONSULTAR')
ON CONFLICT (id_rol, id_permiso) DO NOTHING;
