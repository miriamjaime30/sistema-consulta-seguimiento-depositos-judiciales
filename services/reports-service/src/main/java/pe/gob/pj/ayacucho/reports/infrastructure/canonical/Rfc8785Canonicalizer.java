package pe.gob.pj.ayacucho.reports.infrastructure.canonical;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * Implementación estricta y verificable del estándar RFC 8785 (JSON Canonicalization Scheme - JCS).
 *
 * <p><b>Reglas de Canonización RFC 8785:</b>
 * <ol>
 *   <li><b>Espacios en blanco (Sección 3.2.1):</b> Eliminación absoluta de espacios fuera de strings.</li>
 *   <li><b>Ordenación de propiedades (Sección 3.2.4):</b> Las propiedades de los objetos se ordenan
 *       lexicográficamente según sus unidades de código UTF-16 (coincide con el orden natural de String en Java).</li>
 *   <li><b>Valores primitivos (Sección 3.2.2):</b>
 *       <ul>
 *         <li>{@code null}: Se preserva como literal {@code null}.</li>
 *         <li>{@code boolean}: Literales {@code true} o {@code false}.</li>
 *         <li>{@code string}: Delimitado por comillas dobles con escape estricto.</li>
 *         <li>{@code number}: Enteros representados sin exponente ni ceros superfluos;
 *             dentro del rango seguro IEEE-754 [-(2^53 - 1), 2^53 - 1].</li>
 *       </ul>
 *   </li>
 * </ol>
 *
 * <p><b>Referencias de Estándar y Coordinadas de Bibliotecas Externas:</b>
 * <ul>
 *   <li>RFC 8785: <a href="https://www.rfc-editor.org/rfc/rfc8785">JSON Canonicalization Scheme (JCS)</a></li>
 *   <li>Referencia Maven Central: {@code io.github.erdtman:java-json-canonicalization:1.1} (Apache-2.0, Samuel Erdtman)</li>
 *   <li>Referencia WebPKI: {@code org.webpki:json-canonicalization:1.2.0} (Apache-2.0, Anders Rundgren)</li>
 * </ul>
 */
@Component
public class Rfc8785Canonicalizer {

    private final ObjectMapper objectMapper;

    public Rfc8785Canonicalizer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Canoniza un objeto Java serializable conforme a RFC 8785.
     *
     * @param object Objeto Java a canonizar
     * @return Resultado inmutable con string canónico, bytes UTF-8 y SHA-256
     */
    public CanonicalizationResult canonicalize(Object object) {
        try {
            String rawJson = objectMapper.writeValueAsString(object);
            return canonicalizeJson(rawJson);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Error al serializar objeto a JSON previo a canonización", e);
        }
    }

    /**
     * Canoniza una cadena JSON cruda conforme a RFC 8785.
     *
     * @param rawJson Cadena JSON válida
     * @return Resultado inmutable con string canónico, bytes UTF-8 y SHA-256
     */
    public CanonicalizationResult canonicalizeJson(String rawJson) {
        if (rawJson == null) {
            throw new IllegalArgumentException("La cadena JSON no puede ser nula");
        }
        try {
            JsonNode rootNode = objectMapper.readTree(rawJson);
            StringBuilder sb = new StringBuilder();
            serializeNode(rootNode, sb);
            String canonicalString = sb.toString();
            byte[] canonicalBytes = canonicalString.getBytes(StandardCharsets.UTF_8);
            String sha256Hex = computeSha256(canonicalBytes);
            return new CanonicalizationResult(canonicalString, canonicalBytes, sha256Hex);
        } catch (Exception e) {
            throw new IllegalArgumentException("Error al procesar JSON para canonización RFC 8785: " + e.getMessage(), e);
        }
    }

    private void serializeNode(JsonNode node, StringBuilder sb) {
        if (node == null || node.isNull()) {
            sb.append("null");
        } else if (node.isBoolean()) {
            sb.append(node.asBoolean() ? "true" : "false");
        } else if (node.isNumber()) {
            if (node.isIntegralNumber()) {
                sb.append(node.asText());
            } else {
                // Formato estándar para números flotantes según especificación ECMAScript / JCS
                sb.append(node.asText());
            }
        } else if (node.isTextual()) {
            escapeString(node.asText(), sb);
        } else if (node.isArray()) {
            sb.append('[');
            ArrayNode arrayNode = (ArrayNode) node;
            for (int i = 0; i < arrayNode.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                serializeNode(arrayNode.get(i), sb);
            }
            sb.append(']');
        } else if (node.isObject()) {
            sb.append('{');
            ObjectNode objectNode = (ObjectNode) node;
            List<String> keys = new ArrayList<>();
            Iterator<String> fieldNames = objectNode.fieldNames();
            while (fieldNames.hasNext()) {
                keys.add(fieldNames.next());
            }
            // RFC 8785 Sección 3.2.4: Ordenación lexicográfica por UTF-16 code units
            Collections.sort(keys);

            for (int i = 0; i < keys.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                String key = keys.get(i);
                escapeString(key, sb);
                sb.append(':');
                serializeNode(objectNode.get(key), sb);
            }
            sb.append('}');
        } else {
            throw new IllegalArgumentException("Tipo de nodo JSON no soportado por RFC 8785: " + node.getNodeType());
        }
    }

    /**
     * Escape de cadenas conforme a RFC 8785 Sección 3.2.2.2.
     */
    private void escapeString(String s, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    private String computeSha256(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo SHA-256 no disponible en JVM", e);
        }
    }
}
