-- =============================================================================
-- V11__auditoria_reporte_descarga.sql
-- Auditoría inmutable de generación y descarga de reportes informativos PDF
-- SCS Corte Superior de Justicia de Ayacucho - IMPLEMENT-01A
-- =============================================================================

CREATE TABLE IF NOT EXISTS auditoria_reporte_descarga (
    id                      BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id_usuario              UUID                     NOT NULL,
    tipo_reporte            VARCHAR(60)              NOT NULL,
    sha256_hash             VARCHAR(64)              NOT NULL,
    resultado               VARCHAR(30)              NOT NULL,
    total_registros         INTEGER                  NOT NULL DEFAULT 0,
    id_expediente           BIGINT                   NULL,
    fecha_descarga          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    direccion_ip            VARCHAR(45)              NULL,
    user_agent              VARCHAR(255)             NULL
);

CREATE INDEX IF NOT EXISTS idx_auditoria_reporte_usuario ON auditoria_reporte_descarga (id_usuario);
CREATE INDEX IF NOT EXISTS idx_auditoria_reporte_fecha ON auditoria_reporte_descarga (fecha_descarga);
CREATE INDEX IF NOT EXISTS idx_auditoria_reporte_hash ON auditoria_reporte_descarga (sha256_hash);

-- Control estricto de inmutabilidad: solo INSERT permitido
CREATE OR REPLACE FUNCTION fn_prevent_auditoria_reporte_modification()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'La tabla auditoria_reporte_descarga es estrictamente append-only. Operacion % no permitida.', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE TRIGGER trg_prevent_auditoria_reporte_modification
BEFORE UPDATE OR DELETE ON auditoria_reporte_descarga
FOR EACH ROW
EXECUTE FUNCTION fn_prevent_auditoria_reporte_modification();
