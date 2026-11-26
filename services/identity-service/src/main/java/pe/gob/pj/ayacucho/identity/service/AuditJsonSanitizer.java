package pe.gob.pj.ayacucho.identity.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Iterator;
import java.util.Set;

/**
 * Utilidad compartida para sanitización defensiva de metadatos JSONB de auditoría (RNF-SEC-06).
 * Garantiza que contraseñas, hashes, JWT, refresh tokens, tokens de recuperación y secretos
 * jamás persistan en BD ni se serialicen en respuestas administrativas.
 */
final class AuditJsonSanitizer {

    private static final Logger log = LoggerFactory.getLogger(AuditJsonSanitizer.class);

    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "password", "passwordhash", "currentpassword", "newpassword", "confirmpassword",
            "clave", "hash", "token", "refreshtoken", "accesstoken", "resettoken", "rawtoken",
            "tokenhash", "secret", "secretkey", "jwt", "authorization", "bearer",
            "credential", "credentials", "privatekey"
    );

    private AuditJsonSanitizer() {
    }

    static String serializeAndSanitize(ObjectMapper objectMapper, Object detalles) {
        if (detalles == null) {
            return null;
        }
        try {
            JsonNode tree = objectMapper.valueToTree(detalles);
            sanitizeNodeRecursive(tree);
            return objectMapper.writeValueAsString(tree);
        } catch (Exception e) {
            log.warn("No fue posible sanitizar detalles de auditoría estructurados, omitiendo detalles");
            return "{}";
        }
    }

    static JsonNode parseAndSanitize(ObjectMapper objectMapper, String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return null;
        }
        try {
            JsonNode tree = objectMapper.readTree(rawJson);
            sanitizeNodeRecursive(tree);
            return tree;
        } catch (Exception e) {
            log.warn("No fue posible deserializar detalles JSON de auditoría, retornando nodo vacío");
            return objectMapper.createObjectNode();
        }
    }

    static void sanitizeNodeRecursive(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node instanceof ObjectNode objNode) {
            Iterator<String> fieldNames = objNode.fieldNames();
            while (fieldNames.hasNext()) {
                String field = fieldNames.next();
                String normalized = field.toLowerCase().replace("-", "").replace("_", "");
                if (SENSITIVE_KEYS.contains(normalized)) {
                    fieldNames.remove();
                } else {
                    sanitizeNodeRecursive(objNode.get(field));
                }
            }
        } else if (node instanceof ArrayNode arrayNode) {
            for (JsonNode child : arrayNode) {
                sanitizeNodeRecursive(child);
            }
        }
    }
}
