package pe.gob.pj.ayacucho.identity.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Utilidad compartida para sanitización defensiva de metadatos JSONB de auditoría (RNF-SEC-06).
 * Garantiza que contraseñas, hashes, JWT, refresh tokens, tokens de recuperación y secretos
 * jamás persistan en BD ni se serialicen en respuestas administrativas, evitando falsos positivos
 * sobre identificadores UUID de sesión ({@code tokenId}, {@code tokenAnteriorId}, {@code tokenNuevoId}).
 */
final class AuditJsonSanitizer {

    private static final Logger log = LoggerFactory.getLogger(AuditJsonSanitizer.class);

    private static final Set<String> SENSITIVE_EXACT_KEYS = Set.of(
            "password", "passwordhash", "currentpassword", "newpassword", "confirmpassword",
            "passwd", "pwd", "clave", "contrasena", "hash", "token", "refreshtoken",
            "accesstoken", "resettoken", "rawtoken", "tokenhash", "secret", "secretkey",
            "signingkey", "apikey", "jwt", "authorization", "bearer",
            "credential", "credentials", "privatekey"
    );

    private static final Set<String> SAFE_TOKEN_METADATA_KEYS = Set.of(
            "tokenid", "tokenanteriorid", "tokennuevoid",
            "refreshtokenid", "resettokenid", "tokentype",
            "idrefreshtoken", "idresettoken"
    );

    private static final Pattern BEARER_VALUE_PATTERN =
            Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9\\-._~+/]+=*");

    private static final Pattern COMPACT_JWT_PATTERN =
            Pattern.compile("\\beyJ[A-Za-z0-9_-]{6,}\\.[A-Za-z0-9_-]{6,}\\.[A-Za-z0-9_-]{6,}\\b");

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
            List<String> fieldNames = new ArrayList<>();
            objNode.fieldNames().forEachRemaining(fieldNames::add);
            for (String field : fieldNames) {
                if (isSensitiveKey(field)) {
                    objNode.remove(field);
                } else {
                    JsonNode child = objNode.get(field);
                    if (child != null && child.isTextual()) {
                        String sanitized = sanitizeText(child.asText());
                        if (!sanitized.equals(child.asText())) {
                            objNode.set(field, TextNode.valueOf(sanitized));
                        }
                    } else {
                        sanitizeNodeRecursive(child);
                    }
                }
            }
        } else if (node instanceof ArrayNode arrayNode) {
            for (int i = 0; i < arrayNode.size(); i++) {
                JsonNode child = arrayNode.get(i);
                if (child != null && child.isTextual()) {
                    String sanitized = sanitizeText(child.asText());
                    if (!sanitized.equals(child.asText())) {
                        arrayNode.set(i, TextNode.valueOf(sanitized));
                    }
                } else {
                    sanitizeNodeRecursive(child);
                }
            }
        }
    }

    private static boolean isSensitiveKey(String field) {
        if (field == null) {
            return false;
        }
        String normalized = field.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
        if (SAFE_TOKEN_METADATA_KEYS.contains(normalized)) {
            return false;
        }
        if (SENSITIVE_EXACT_KEYS.contains(normalized)) {
            return true;
        }
        return normalized.contains("password")
                || normalized.contains("contrasena")
                || normalized.contains("passwd")
                || normalized.contains("secret")
                || normalized.contains("privatekey")
                || normalized.contains("credential")
                || normalized.contains("authorization")
                || normalized.contains("token")
                || normalized.contains("bearer")
                || normalized.contains("jwt");
    }

    private static String sanitizeText(String rawValue) {
        if (rawValue == null || rawValue.isEmpty()) {
            return rawValue;
        }
        String redacted = BEARER_VALUE_PATTERN.matcher(rawValue).replaceAll("Bearer [REDACTED]");
        return COMPACT_JWT_PATTERN.matcher(redacted).replaceAll("[REDACTED_JWT]");
    }
}
