-- ═════════════════════════════════════════════════════════════════════════════
-- V8: Índice parcial covering para la bandeja paginada de solicitudes pendientes
--
-- Proyecto: Sistema Web de Consulta y Seguimiento de Depósitos Judiciales
-- Microservicio: judicial-service
-- Tarea: TASK-GLOBAL-02-FIX-02
--
-- JUSTIFICACIÓN:
--   Optimiza GET /api/v1/solicitudes-cambio/pendientes con filtro
--   estado_solicitud = 'PENDIENTE', filtro RBAC tipo_cambio IN (...) y orden
--   FIFO determinista (fecha_registro ASC, id_solicitud_cambio ASC).
--   El predicado parcial excluye las filas terminales (APROBADA, RECHAZADA) y
--   las OBSERVADA, manteniendo compacto el árbol B-Tree en public.solicitud_cambio.
--   El uso de INCLUDE (tipo_cambio) permite evaluar el filtro RBAC directamente
--   en las páginas hoja del índice (PostgreSQL 16).
-- ═════════════════════════════════════════════════════════════════════════════

SET LOCAL lock_timeout = '5s';

CREATE INDEX IF NOT EXISTS idx_solicitud_pendiente_fecha_id
    ON public.solicitud_cambio (fecha_registro ASC, id_solicitud_cambio ASC)
    INCLUDE (tipo_cambio)
    WHERE estado_solicitud = 'PENDIENTE';
