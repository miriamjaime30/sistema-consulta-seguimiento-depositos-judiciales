package pe.gob.pj.ayacucho.identity.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.identity.domain.AuditoriaIdentity;
import pe.gob.pj.ayacucho.identity.repository.AuditoriaIdentityRepository;

import java.util.Iterator;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Implementación de {@link AuditoriaIdentityService} con sanitización estricta de JSON (AC-01, RNF-SEC-06).
 */
@Service
public class AuditoriaIdentityServiceImpl implements AuditoriaIdentityService {

    private static final Logger log = LoggerFactory.getLogger(AuditoriaIdentityServiceImpl.class);

    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "password", "passwordhash", "password_hash", "clave", "hash",
            "token", "refreshtoken", "accesstoken", "secret", "secretkey", "jwt"
    );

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
        String sanitizedJson = serializeAndSanitize(detalles);

        AuditoriaIdentity auditoria = new AuditoriaIdentity(
                idUsuarioOperacion,
                nombreUsuarioOperacion,
                operacion,
                entidad,
                idEntidad,
                sanitizedJson,
                direccionIp
        );

        auditoriaRepository.save(auditoria);
    }

    private String serializeAndSanitize(Object detalles) {
        if (detalles == null) {
            return null;
        }
        try {
            JsonNode tree = objectMapper.valueToTree(detalles);
            if (tree.isObject()) {
                sanitizeNode((ObjectNode) tree);
            }
            return objectMapper.writeValueAsString(tree);
        } catch (Exception e) {
            log.warn("No fue posible sanitizar detalles de auditoría estructurados, omitiendo detalles");
            return "{}";
        }
    }

    private void sanitizeNode(ObjectNode node) {
        Iterator<String> fieldNames = node.fieldNames();
        while (fieldNames.hasNext()) {
            String field = fieldNames.next();
            String lower = field.toLowerCase().replace("-", "").replace("_", "");
            if (SENSITIVE_KEYS.contains(lower)) {
                fieldNames.remove();
            } else {
                JsonNode child = node.get(field);
                if (child.isObject()) {
                    sanitizeNode((ObjectNode) child);
                }
            }
        }
    }
}
