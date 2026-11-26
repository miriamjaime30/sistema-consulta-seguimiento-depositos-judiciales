package pe.gob.pj.ayacucho.identity.controller;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.gob.pj.ayacucho.identity.dto.audit.AuditEventResponse;
import pe.gob.pj.ayacucho.identity.service.AuditQueryService;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Controlador REST administrativo para la consulta segura de la bitácora de auditoría (RF-40).
 * <p>
 * Acceso estrictamente limitado mediante la autoridad granular {@code AUDITORIA_IDENTITY_CONSULTAR}.
 */
@RestController
@RequestMapping("/api/v1/audit")
public class AuditController {

    private final AuditQueryService auditQueryService;

    public AuditController(AuditQueryService auditQueryService) {
        this.auditQueryService = Objects.requireNonNull(auditQueryService, "auditQueryService no puede ser nulo");
    }

    @GetMapping("/events")
    @PreAuthorize("hasAuthority('AUDITORIA_IDENTITY_CONSULTAR')")
    public ResponseEntity<Page<AuditEventResponse>> searchAuditEvents(
            @RequestParam(required = false) UUID usuarioId,
            @RequestParam(required = false) String username,
            @RequestParam(required = false) String operacion,
            @RequestParam(required = false) String entidad,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant until,
            @PageableDefault(size = 20, sort = "fechaOperacion", direction = Sort.Direction.DESC) Pageable pageable) {
        Page<AuditEventResponse> page = auditQueryService.searchAuditEvents(
                usuarioId,
                username,
                operacion,
                entidad,
                from,
                until,
                pageable
        );
        return ResponseEntity.ok(page);
    }
}
