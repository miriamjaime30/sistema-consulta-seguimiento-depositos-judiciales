package pe.gob.pj.ayacucho.reports.persistence.fencing;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Resultado de la adquisición o intento de reserva de lease sobre un evento.
 * Representa los estados devueltos por {@code reports.fn_adquirir_lease}.
 */
public record LeaseAcquisitionResult(
        String resultado,
        UUID leaseToken,
        long fenceVersion,
        String estadoInbox,
        int intentos,
        OffsetDateTime leasedAt,
        OffsetDateTime leaseExpiresAt
) {
    public boolean isAdquirido() {
        return "ADQUIRIDO".equalsIgnoreCase(resultado) || "REANUDADO_RECUPERADO".equalsIgnoreCase(resultado);
    }

    public boolean isDuplicadoExacto() {
        return "DUPLICADO_EXACTO".equalsIgnoreCase(resultado);
    }

    public boolean isColisionIdentidad() {
        return "COLISION_IDENTIDAD".equalsIgnoreCase(resultado);
    }

    public boolean isBloqueadoActivo() {
        return "BLOQUEADO_ACTIVO".equalsIgnoreCase(resultado);
    }

    public boolean isMaxIntentosExcedido() {
        return "MAX_INTENTOS_EXCEDIDO".equalsIgnoreCase(resultado);
    }
}
