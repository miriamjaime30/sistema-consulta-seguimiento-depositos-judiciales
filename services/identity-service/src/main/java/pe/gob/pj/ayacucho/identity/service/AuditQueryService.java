package pe.gob.pj.ayacucho.identity.service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import pe.gob.pj.ayacucho.identity.dto.audit.AuditEventResponse;

import java.time.Instant;
import java.util.UUID;

/**
 * Servicio de consulta paginada, filtrada y segura de la bitácora {@code auditoria_identity} (RF-40).
 */
public interface AuditQueryService {

    Page<AuditEventResponse> searchAuditEvents(
            UUID usuarioId,
            String username,
            String operacion,
            String entidad,
            Instant from,
            Instant until,
            Pageable pageable
    );
}
