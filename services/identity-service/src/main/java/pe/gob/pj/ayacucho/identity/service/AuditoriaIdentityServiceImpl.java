package pe.gob.pj.ayacucho.identity.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.identity.domain.AuditoriaIdentity;
import pe.gob.pj.ayacucho.identity.repository.AuditoriaIdentityRepository;

import java.util.Objects;
import java.util.UUID;

/**
 * Implementación de {@link AuditoriaIdentityService} con sanitización estricta de JSON
 * y soporte transaccional tanto atómico ({@code REQUIRED}) como independiente ({@code REQUIRES_NEW})
 * para eventos de seguridad que sobreviven a un rollback (AC-01, RF-38, RNF-SEC-06).
 */
@Service
public class AuditoriaIdentityServiceImpl implements AuditoriaIdentityService {

    private static final int MAX_USERNAME_LENGTH = 50;
    private static final int MAX_OPERATION_LENGTH = 30;
    private static final int MAX_ENTITY_LENGTH = 60;
    private static final int MAX_IP_LENGTH = 45;

    private final AuditoriaIdentityRepository auditoriaRepository;
    private final ObjectMapper objectMapper;

    public AuditoriaIdentityServiceImpl(
            AuditoriaIdentityRepository auditoriaRepository,
            ObjectMapper objectMapper) {
        this.auditoriaRepository = Objects.requireNonNull(auditoriaRepository, "auditoriaRepository no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
    }

    @Override
    @Transactional
    public void registrarEvento(
            UUID idUsuarioOperacion,
            String nombreUsuarioOperacion,
            String operacion,
            String entidad,
            String idEntidad,
            Object detalles,
            String direccionIp) {
        persistAudit(idUsuarioOperacion, nombreUsuarioOperacion, operacion, entidad, idEntidad, detalles, direccionIp);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void registrarEventoIndependiente(
            UUID idUsuarioOperacion,
            String nombreUsuarioOperacion,
            String operacion,
            String entidad,
            String idEntidad,
            Object detalles,
            String direccionIp) {
        persistAudit(idUsuarioOperacion, nombreUsuarioOperacion, operacion, entidad, idEntidad, detalles, direccionIp);
    }

    private void persistAudit(
            UUID idUsuarioOperacion,
            String nombreUsuarioOperacion,
            String operacion,
            String entidad,
            String idEntidad,
            Object detalles,
            String direccionIp) {
        String sanitizedJson = AuditJsonSanitizer.serializeAndSanitize(objectMapper, detalles);

        AuditoriaIdentity auditoria = new AuditoriaIdentity(
                idUsuarioOperacion,
                truncate(nombreUsuarioOperacion, MAX_USERNAME_LENGTH),
                requireNonBlankAndBound(operacion, MAX_OPERATION_LENGTH, "operacion"),
                requireNonBlankAndBound(entidad, MAX_ENTITY_LENGTH, "entidad"),
                idEntidad,
                sanitizedJson,
                truncate(direccionIp, MAX_IP_LENGTH)
        );

        auditoriaRepository.save(auditoria);
    }

    private String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) : trimmed;
    }

    private String requireNonBlankAndBound(String value, int maxLength, String fieldName) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("El campo de auditoría '" + fieldName + "' es obligatorio");
        }
        String trimmed = value.trim();
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) : trimmed;
    }
}
