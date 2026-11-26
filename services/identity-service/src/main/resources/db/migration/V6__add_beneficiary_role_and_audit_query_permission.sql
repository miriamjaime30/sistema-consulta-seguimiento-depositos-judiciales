-- ═══════════════════════════════════════════════════════════════════════════
-- Flyway Migration: V6__add_beneficiary_role_and_audit_query_permission.sql
-- Microservicio: identity-service
-- Proyecto: SCS_CorteSuperiorJusticia
-- Corte Superior de Justicia de Ayacucho
-- ═══════════════════════════════════════════════════════════════════════════
-- Cierre RBAC IAM (TASK-GLOBAL-RELEASE-FASTTRACK-02):
--   1. Incorpora el rol ciudadano BENEFICIARIO (V1–V5 se mantienen intactos).
--   2. Registra los permisos mínimos exclusivos para BENEFICIARIO:
--      - BENEFICIARIO_EXPEDIENTE_CONSULTAR (EXPEDIENTES)
--      - BENEFICIARIO_DEPOSITO_CONSULTAR   (JUDICIAL)
--      - REPORTE_PROPIO_CONSULTAR          (REPORTES - separado de REPORTE_CONSULTAR)
--      - CONSTANCIA_SOLICITAR              (REPORTES)
--   3. Incorpora AUDITORIA_IDENTITY_CONSULTAR (IDENTIDAD) exclusivamente para ADMINISTRADOR.
-- ═══════════════════════════════════════════════════════════════════════════

-- ── 1. Rol ciudadano BENEFICIARIO ──────────────────────────────────────────
INSERT INTO rol (nombre_rol, descripcion) VALUES
('BENEFICIARIO', 'Justiciable beneficiario autorizado para consultar sus expedientes, depósitos, reportes propios y solicitar constancias')
ON CONFLICT (nombre_rol) DO NOTHING;

-- ── 2. Permisos granulares mínimos ─────────────────────────────────────────
INSERT INTO permiso (codigo_permiso, descripcion, modulo) VALUES
('BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'Permite al beneficiario consultar sus propios expedientes judiciales autorizados', 'EXPEDIENTES'),
('BENEFICIARIO_DEPOSITO_CONSULTAR', 'Permite al beneficiario consultar sus propios depósitos judiciales vigentes e historial', 'JUDICIAL'),
('REPORTE_PROPIO_CONSULTAR', 'Permite al beneficiario consultar y descargar sus propios reportes informativos no oficiales', 'REPORTES'),
('CONSTANCIA_SOLICITAR', 'Permite al beneficiario solicitar una constancia oficial de sus depósitos judiciales', 'REPORTES'),
('AUDITORIA_IDENTITY_CONSULTAR', 'Permite al administrador consultar el historial paginado de auditoría de identidad', 'IDENTIDAD')
ON CONFLICT (codigo_permiso) DO NOTHING;

-- ── 3. Asignación estricta a BENEFICIARIO (sin permisos internos ni admin) ─
INSERT INTO rol_permiso (id_rol, id_permiso)
SELECT r.id_rol, p.id_permiso
FROM rol r, permiso p
WHERE r.nombre_rol = 'BENEFICIARIO'
  AND p.codigo_permiso IN (
      'BENEFICIARIO_EXPEDIENTE_CONSULTAR',
      'BENEFICIARIO_DEPOSITO_CONSULTAR',
      'REPORTE_PROPIO_CONSULTAR',
      'CONSTANCIA_SOLICITAR'
  )
ON CONFLICT (id_rol, id_permiso) DO NOTHING;

-- ── 4. Asignación exclusiva de AUDITORIA_IDENTITY_CONSULTAR a ADMINISTRADOR ─
INSERT INTO rol_permiso (id_rol, id_permiso)
SELECT r.id_rol, p.id_permiso
FROM rol r, permiso p
WHERE r.nombre_rol = 'ADMINISTRADOR'
  AND p.codigo_permiso = 'AUDITORIA_IDENTITY_CONSULTAR'
ON CONFLICT (id_rol, id_permiso) DO NOTHING;
