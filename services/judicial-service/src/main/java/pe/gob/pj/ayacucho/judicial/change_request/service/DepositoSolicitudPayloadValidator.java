package pe.gob.pj.ayacucho.judicial.change_request.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.shared.validation.ValidacionTextoJudicial;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Validador estricto y normalizador de payloads JSON {@code datosPropuestos}
 * para solicitudes de cambio de depósitos judiciales ({@code ALTA_DEPOSITO},
 * {@code MODIFICACION_DEPOSITO}, {@code ANULACION_DEPOSITO}).
 *
 * <p>Rechaza propiedades desconocidas, claves duplicadas, conversiones silenciosas
 * de tipos, pérdida de precisión decimal en importes {@code NUMERIC(12,2)} y
 * mutaciones de campos bancarios/financieros inmutables en {@code MODIFICACION_DEPOSITO}.
 */
final class DepositoSolicitudPayloadValidator {

    private static final BigDecimal MONTO_MIN = new BigDecimal("0.01");
    private static final BigDecimal MONTO_MAX = new BigDecimal("9999999999.99");
    private static final Pattern SHA256_HEX_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");

    /** TASK-77J: el archivo del proveído y su hash deben indicarse, conservarse o eliminarse conjuntamente. */
    static final String MENSAJE_PROVEIDO_INCOMPLETO =
        "El proveído debe indicarse de forma completa: el identificador del archivo (proveidoArchivoUuid) y su "
            + "hash (proveidoHashSha256) se registran, conservan o eliminan siempre juntos.";

    private static final Set<String> CAMPOS_ALTA = Set.of(
        "accion", "idExpediente", "idBeneficiario", "numeroDeposito",
        "depositante", "moneda", "monto", "fechaEmision",
        "organoJurisdiccional", "secretario", "demandante", "demandado",
        "motivoDeposito", "proveidoArchivoUuid", "proveidoHashSha256"
    );

    /**
     * TASK-UX-03 (D): {@code numeroDepositoVerificado} es opcional y no forma parte del cambio propuesto: es el número oficial
     * que el solicitante verificó en pantalla. Si se envía, el servicio exige que coincida con el del depósito
     * indicado por {@code idDeposito}; no se persiste en el payload canónico.
     */
    private static final Set<String> CAMPOS_MODIFICACION = Set.of(
        "accion", "organoJurisdiccional", "secretario", "demandante", "demandado",
        "motivoDeposito", "motivoCambio",
        "proveidoArchivoUuid", "proveidoHashSha256", "numeroDepositoVerificado"
    );

    /** TASK-UX-03 (E): margen de desfase de reloj admitido para la fecha de emisión (igual que el frontend). */
    static final Duration MARGEN_RELOJ = Duration.ofMinutes(5);

    private static final Set<String> CAMPOS_ANULACION = Set.of(
        "accion", "estadoDeposito", "motivo"
    );

    private final ObjectMapper strictMapper;
    private final Clock clock;

    DepositoSolicitudPayloadValidator(ObjectMapper baseMapper) {
        this(baseMapper, Clock.systemUTC());
    }

    DepositoSolicitudPayloadValidator(ObjectMapper baseMapper, Clock clock) {
        this.clock = clock != null ? clock : Clock.systemUTC();
        ObjectMapper copy = (baseMapper != null ? baseMapper : new ObjectMapper()).copy();
        copy.setNodeFactory(JsonNodeFactory.withExactBigDecimals(true));
        copy.configure(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS, true);
        copy.configure(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, true);
        copy.configure(JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN, true);
        copy.setSerializationInclusion(JsonInclude.Include.ALWAYS);
        this.strictMapper = copy;
    }

    ValidatedDepositoPayload validateAndNormalize(TipoCambio tipoCambio,
                                                  String rawJson,
                                                  Long expectedIdExpediente) {
        return validateAndNormalize(tipoCambio, rawJson, expectedIdExpediente, null);
    }

    /**
     * Valida y normaliza el payload en el REGISTRO de la solicitud.
     *
     * <p>TASK-UX-03: además de la estructura, aplica las reglas de negocio de captura (moneda controlada, fecha de
     * emisión no futura ni anterior al año del expediente y formato de nombres y textos). Estas reglas solo se
     * aplican al registrar: la aprobación vuelve a interpretar el payload persistido con {@link #parseAlta} y
     * {@link #parseModificacion}, que no las aplican, para no bloquear solicitudes registradas antes de su entrada
     * en vigor.
     *
     * @param anioExpediente año judicial del expediente (ALTA_DEPOSITO); null omite la regla de año mínimo.
     */
    ValidatedDepositoPayload validateAndNormalize(TipoCambio tipoCambio,
                                                  String rawJson,
                                                  Long expectedIdExpediente,
                                                  Integer anioExpediente) {
        JsonNode root = parseStrictObject(tipoCambio, rawJson);

        return switch (tipoCambio) {
            case ALTA_DEPOSITO -> validarAlta(root, expectedIdExpediente, anioExpediente);
            case MODIFICACION_DEPOSITO -> validarModificacion(root);
            case ANULACION_DEPOSITO -> validarAnulacion(root);
            case REVOCACION_ASOCIACION -> throw new IllegalArgumentException(
                "Tipo de cambio no aplicable a validación de depósitos");
        };
    }

    AltaDepositoData parseAlta(String rawJson, Long expectedIdExpediente) {
        JsonNode root = parseStrictObject(TipoCambio.ALTA_DEPOSITO, rawJson);
        return extractAltaData(root, expectedIdExpediente);
    }

    ModificacionDepositoData parseModificacion(String rawJson) {
        JsonNode root = parseStrictObject(TipoCambio.MODIFICACION_DEPOSITO, rawJson);
        return extractModificacionData(root);
    }

    private JsonNode parseStrictObject(TipoCambio tipoCambio, String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            throw new IllegalArgumentException(
                "Los datos propuestos son obligatorios para " + tipoCambio.name());
        }

        JsonNode root;
        try {
            root = strictMapper.readTree(rawJson);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException(
                "Formato JSON inválido en datosPropuestos para " + tipoCambio.name(), ex);
        }

        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException(
                "datosPropuestos debe ser un objeto JSON válido para " + tipoCambio.name());
        }
        return root;
    }

    private ValidatedDepositoPayload validarAlta(JsonNode root, Long expectedIdExpediente, Integer anioExpediente) {
        AltaDepositoData data = extractAltaData(root, expectedIdExpediente);
        validarReglasCapturaAlta(data, anioExpediente);

        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("accion", TipoCambio.ALTA_DEPOSITO.name());
        canonical.put("idExpediente", data.idExpediente());
        if (data.idBeneficiario() != null) {
            canonical.put("idBeneficiario", data.idBeneficiario());
        }
        canonical.put("numeroDeposito", data.numeroDeposito());
        canonical.put("depositante", data.depositante());
        canonical.put("moneda", data.moneda());
        canonical.put("monto", data.monto());
        canonical.put("fechaEmision", data.fechaEmision().toString());
        canonical.put("organoJurisdiccional", data.organoJurisdiccional());
        canonical.put("secretario", data.secretario());
        canonical.put("demandante", data.demandante());
        canonical.put("demandado", data.demandado());
        if (data.motivoDeposito() != null) {
            canonical.put("motivoDeposito", data.motivoDeposito());
        }
        if (data.proveidoArchivoUuid() != null) {
            canonical.put("proveidoArchivoUuid", data.proveidoArchivoUuid().toString());
        }
        if (data.proveidoHashSha256() != null) {
            canonical.put("proveidoHashSha256", data.proveidoHashSha256());
        }

        return new ValidatedDepositoPayload(serializar(canonical), data.numeroDeposito(), data.idBeneficiario());
    }

    /**
     * TASK-UX-03 (E): reglas de negocio del alta que la estructura del JSON no expresa.
     */
    private void validarReglasCapturaAlta(AltaDepositoData data, Integer anioExpediente) {
        // TASK-UX-03 (E): el número de depósito se captura en mayúsculas (el formulario lo normaliza), de modo que
        // «dep-1» y «DEP-1» no puedan registrarse como números distintos y eludir la unicidad.
        if (!ValidacionTextoJudicial.esNumeroDeposito(data.numeroDeposito())) {
            throw new IllegalArgumentException(
                "El número de depósito debe escribirse en mayúsculas y contener solo letras, dígitos, guiones, puntos o barras");
        }
        if (!ValidacionTextoJudicial.MONEDAS_PERMITIDAS.contains(data.moneda())) {
            throw new IllegalArgumentException(
                "La moneda debe ser uno de los códigos admitidos: " + String.join(", ",
                    ValidacionTextoJudicial.MONEDAS_PERMITIDAS.stream().sorted().toList()));
        }
        Instant limiteFuturo = clock.instant().plus(MARGEN_RELOJ);
        if (data.fechaEmision().isAfter(limiteFuturo)) {
            throw new IllegalArgumentException("La fecha de emisión no puede ser posterior a la fecha y hora actuales");
        }
        if (anioExpediente != null
                && data.fechaEmision().atZone(ZoneOffset.UTC).getYear() < anioExpediente) {
            throw new IllegalArgumentException(
                "La fecha de emisión no puede ser anterior al año del expediente (" + anioExpediente + ")");
        }
        ValidacionTextoJudicial.exigirTextoInstitucional("depositante", data.depositante());
        validarTextosProcesales(data.organoJurisdiccional(), data.secretario(), data.demandante(), data.demandado());
        // TASK-UX-03C (D4): misma regla que el formulario para el motivo del depósito (opcional).
        ValidacionTextoJudicial.exigirTextoInstitucionalOpcional("motivoDeposito", data.motivoDeposito());
    }

    private static void validarTextosProcesales(String organo, String secretario, String demandante, String demandado) {
        ValidacionTextoJudicial.exigirTextoInstitucional("organoJurisdiccional", organo);
        ValidacionTextoJudicial.exigirNombrePersona("secretario", secretario);
        ValidacionTextoJudicial.exigirTextoInstitucional("demandante", demandante);
        ValidacionTextoJudicial.exigirTextoInstitucional("demandado", demandado);
    }

    private AltaDepositoData extractAltaData(JsonNode root, Long expectedIdExpediente) {
        if (expectedIdExpediente == null || expectedIdExpediente <= 0) {
            throw new IllegalArgumentException(
                "El identificador del expediente (idExpediente) es obligatorio para ALTA_DEPOSITO");
        }
        rechazarPropiedadesDesconocidas(root, CAMPOS_ALTA, TipoCambio.ALTA_DEPOSITO);
        validarAccionSiPresente(root, TipoCambio.ALTA_DEPOSITO);

        Long idExpedientePayload = optionalPositiveLong(root, "idExpediente");
        if (idExpedientePayload != null && !Objects.equals(idExpedientePayload, expectedIdExpediente)) {
            throw new IllegalArgumentException(
                "El campo idExpediente de datosPropuestos no coincide con el expediente de la solicitud");
        }

        Long idBeneficiario = optionalPositiveLong(root, "idBeneficiario");
        String numeroDeposito = requireText(root, "numeroDeposito", 50,
            "El número de depósito es obligatorio en datosPropuestos");
        String depositante = requireText(root, "depositante", 150,
            "El depositante es obligatorio en datosPropuestos");
        String monedaRaw = optionalText(root, "moneda", 10);
        String moneda = (monedaRaw == null || monedaRaw.isBlank()) ? "PEN" : monedaRaw.toUpperCase(Locale.ROOT);
        BigDecimal monto = requireMonto(root, "monto");
        Instant fechaEmision = requireInstant(root, "fechaEmision");
        String organo = requireText(root, "organoJurisdiccional", 150,
            "El órgano jurisdiccional es obligatorio en datosPropuestos");
        String secretario = requireText(root, "secretario", 100,
            "El secretario es obligatorio en datosPropuestos");
        String demandante = requireText(root, "demandante", 150,
            "El demandante es obligatorio en datosPropuestos");
        String demandado = requireText(root, "demandado", 150,
            "El demandado es obligatorio en datosPropuestos");
        String motivoDeposito = optionalText(root, "motivoDeposito", 200);
        UUID proveidoUuid = optionalUuid(root, "proveidoArchivoUuid");
        String proveidoHash = optionalSha256(root, "proveidoHashSha256");
        // TASK-77J: el archivo del proveído y su hash son una unidad (ambos o ninguno).
        if ((proveidoUuid == null) != (proveidoHash == null)) {
            throw new IllegalArgumentException(MENSAJE_PROVEIDO_INCOMPLETO);
        }

        return new AltaDepositoData(
            expectedIdExpediente,
            idBeneficiario,
            numeroDeposito,
            depositante,
            moneda,
            monto,
            fechaEmision,
            organo,
            secretario,
            demandante,
            demandado,
            motivoDeposito,
            proveidoUuid,
            proveidoHash
        );
    }

    private ValidatedDepositoPayload validarModificacion(JsonNode root) {
        ModificacionDepositoData data = extractModificacionData(root);
        validarTextosProcesales(data.organoJurisdiccional(), data.secretario(), data.demandante(), data.demandado());
        exigirMotivoCambioSustantivo(data.motivoCambio());
        // TASK-UX-03C (D4): si la modificación propone un motivo del depósito, cumple la regla del formulario.
        ValidacionTextoJudicial.exigirTextoInstitucionalOpcional("motivoDeposito", data.motivoDeposito().resolveAgainst(null));
        // TASK-UX-03C (D5): obligatorio. El servicio lo compara siempre con el depósito objetivo; su ausencia ya no
        // desactiva la verificación.
        String numeroDepositoVerificado = requireText(root, "numeroDepositoVerificado", 50,
            "El número de depósito verificado (numeroDepositoVerificado) es obligatorio en datosPropuestos");

        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("accion", TipoCambio.MODIFICACION_DEPOSITO.name());
        canonical.put("organoJurisdiccional", data.organoJurisdiccional());
        canonical.put("secretario", data.secretario());
        canonical.put("demandante", data.demandante());
        canonical.put("demandado", data.demandado());
        putOptionalField(canonical, "motivoDeposito", data.motivoDeposito(), v -> v);
        canonical.put("motivoCambio", data.motivoCambio());
        putOptionalField(canonical, "proveidoArchivoUuid", data.proveidoArchivoUuid(), UUID::toString);
        putOptionalField(canonical, "proveidoHashSha256", data.proveidoHashSha256(), v -> v);

        return new ValidatedDepositoPayload(serializar(canonical), numeroDepositoVerificado, null);
    }

    private ModificacionDepositoData extractModificacionData(JsonNode root) {
        rechazarPropiedadesDesconocidas(root, CAMPOS_MODIFICACION, TipoCambio.MODIFICACION_DEPOSITO);
        validarAccionSiPresente(root, TipoCambio.MODIFICACION_DEPOSITO);

        String organo = requireText(root, "organoJurisdiccional", 150,
            "El órgano jurisdiccional es obligatorio en datosPropuestos");
        String secretario = requireText(root, "secretario", 100,
            "El secretario es obligatorio en datosPropuestos");
        String demandante = requireText(root, "demandante", 150,
            "El demandante es obligatorio en datosPropuestos");
        String demandado = requireText(root, "demandado", 150,
            "El demandado es obligatorio en datosPropuestos");
        OptionalField<String> motivoDeposito = optionalTriStateText(root, "motivoDeposito", 200);
        String motivoCambio = requireText(root, "motivoCambio", MOTIVO_CAMBIO_MAX,
            "El motivo de modificación (motivoCambio) es obligatorio en datosPropuestos");
        OptionalField<UUID> proveidoUuid = optionalTriStateUuid(root, "proveidoArchivoUuid");
        OptionalField<String> proveidoHash = optionalTriStateSha256(root, "proveidoHashSha256");
        validarProveidoComoUnidad(proveidoUuid, proveidoHash);

        return new ModificacionDepositoData(
            organo,
            secretario,
            demandante,
            demandado,
            motivoDeposito,
            motivoCambio,
            proveidoUuid,
            proveidoHash
        );
    }

    private ValidatedDepositoPayload validarAnulacion(JsonNode root) {
        rechazarPropiedadesDesconocidas(root, CAMPOS_ANULACION, TipoCambio.ANULACION_DEPOSITO);
        validarAccionSiPresente(root, TipoCambio.ANULACION_DEPOSITO);

        String estadoDeposito = optionalText(root, "estadoDeposito", 40);
        if (estadoDeposito != null && !"ANULADO".equals(estadoDeposito)) {
            throw new IllegalArgumentException(
                "El campo estadoDeposito en ANULACION_DEPOSITO solo admite el valor 'ANULADO'");
        }
        String motivo = requireText(root, "motivo", 500,
            "El motivo de anulación es obligatorio en datosPropuestos");

        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("accion", TipoCambio.ANULACION_DEPOSITO.name());
        canonical.put("estadoDeposito", "ANULADO");
        canonical.put("motivo", motivo);

        return new ValidatedDepositoPayload(serializar(canonical), null, null);
    }

    private void rechazarPropiedadesDesconocidas(JsonNode root, Set<String> permitidos, TipoCambio tipo) {
        Iterator<String> fields = root.fieldNames();
        while (fields.hasNext()) {
            String field = fields.next();
            if (!permitidos.contains(field)) {
                throw new IllegalArgumentException(
                    "Propiedad no permitida en datosPropuestos para " + tipo.name() + ": " + field);
            }
        }
    }

    private void validarAccionSiPresente(JsonNode root, TipoCambio esperada) {
        String accion = optionalText(root, "accion", 50);
        if (accion != null && !esperada.name().equals(accion)) {
            throw new IllegalArgumentException(
                "El campo accion en datosPropuestos debe corresponder a " + esperada.name());
        }
    }

    /** TASK-UX-03C (D4): misma regla que el formulario (ModificacionDepositoPanel). */
    static final int MOTIVO_CAMBIO_MIN = 10;
    static final int MOTIVO_CAMBIO_MAX = 500;

    /**
     * TASK-UX-03C (D4): el motivo de una modificación queda en la trazabilidad de cuatro ojos y debe describir el
     * cambio: al menos {@value #MOTIVO_CAMBIO_MIN} caracteres (sin contar espacios extremos) y al menos una letra.
     * No se restringe la puntuación ni los dígitos (p. ej. «Res. N.° 123-2026»).
     */
    static void exigirMotivoCambioSustantivo(String motivoRecortado) {
        if (motivoRecortado.codePointCount(0, motivoRecortado.length()) < MOTIVO_CAMBIO_MIN) {
            throw new IllegalArgumentException(
                "El motivo de modificación (motivoCambio) debe tener al menos " + MOTIVO_CAMBIO_MIN + " caracteres");
        }
        if (motivoRecortado.codePoints().noneMatch(Character::isLetter)) {
            throw new IllegalArgumentException(
                "El motivo de modificación (motivoCambio) debe contener texto descriptivo (al menos una letra)");
        }
    }

    private String requireText(JsonNode root, String field, int maxLength, String missingMsg) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            throw new IllegalArgumentException(missingMsg);
        }
        if (!node.isTextual()) {
            throw new IllegalArgumentException(
                "El campo '" + field + "' debe ser una cadena de texto sin conversiones implícitas");
        }
        String trimmed = node.textValue().trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(missingMsg);
        }
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(
                "El campo '" + field + "' no puede exceder los " + maxLength + " caracteres");
        }
        return trimmed;
    }

    private String optionalText(JsonNode root, String field, int maxLength) {
        return optionalTriStateText(root, field, maxLength).resolveAgainst(null);
    }

    private OptionalField<String> optionalTriStateText(JsonNode root, String field, int maxLength) {
        return parseTriState(
            root,
            field,
            "El campo '" + field + "' debe ser una cadena de texto sin conversiones implícitas",
            trimmed -> {
                if (trimmed.length() > maxLength) {
                    throw new IllegalArgumentException(
                        "El campo '" + field + "' no puede exceder los " + maxLength + " caracteres");
                }
                return trimmed;
            });
    }

    private BigDecimal requireMonto(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            throw new IllegalArgumentException("El monto es obligatorio en datosPropuestos");
        }
        if (!node.isNumber() || node.isBoolean()) {
            throw new IllegalArgumentException(
                "El campo '" + field + "' debe ser un valor numérico decimal exacto");
        }
        BigDecimal raw = node.decimalValue();
        BigDecimal stripped = raw.stripTrailingZeros();
        if (stripped.scale() > 2) {
            throw new IllegalArgumentException(
                "El monto no puede tener más de 2 decimales (escala máxima NUMERIC(12,2))");
        }
        if (raw.compareTo(MONTO_MIN) < 0) {
            throw new IllegalArgumentException("El monto debe ser mayor o igual a 0.01");
        }
        if (raw.compareTo(MONTO_MAX) > 0) {
            throw new IllegalArgumentException("El monto excede el límite máximo permitido (NUMERIC(12,2))");
        }
        return raw.setScale(2, RoundingMode.UNNECESSARY);
    }

    private Instant requireInstant(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            throw new IllegalArgumentException("La fecha de emisión (fechaEmision) es obligatoria en datosPropuestos");
        }
        if (!node.isTextual() || node.textValue().isBlank()) {
            throw new IllegalArgumentException(
                "El campo 'fechaEmision' debe ser una cadena ISO-8601 UTC válida");
        }
        try {
            return Instant.parse(node.textValue().trim());
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException(
                "El campo 'fechaEmision' debe tener formato ISO-8601 válido (ej. 2026-11-26T10:00:00Z)");
        }
    }

    private Long optionalPositiveLong(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber() || !node.canConvertToLong()) {
            throw new IllegalArgumentException(
                "El campo '" + field + "' debe ser un número entero válido");
        }
        long value = node.longValue();
        if (value <= 0) {
            throw new IllegalArgumentException(
                "El campo '" + field + "' debe ser un identificador positivo");
        }
        return value;
    }

    private UUID optionalUuid(JsonNode root, String field) {
        return optionalTriStateUuid(root, field).resolveAgainst(null);
    }

    private OptionalField<UUID> optionalTriStateUuid(JsonNode root, String field) {
        return parseTriState(
            root,
            field,
            "El campo '" + field + "' debe ser una cadena UUID válida",
            trimmed -> {
                try {
                    return UUID.fromString(trimmed);
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException("El campo '" + field + "' no tiene un formato UUID válido");
                }
            });
    }

    private String optionalSha256(JsonNode root, String field) {
        return optionalTriStateSha256(root, field).resolveAgainst(null);
    }

    private OptionalField<String> optionalTriStateSha256(JsonNode root, String field) {
        return parseTriState(
            root,
            field,
            "El campo '" + field + "' debe ser una cadena hexadecimal SHA-256 de 64 caracteres",
            trimmed -> {
                if (!SHA256_HEX_PATTERN.matcher(trimmed).matches()) {
                    throw new IllegalArgumentException(
                        "El campo '" + field + "' debe tener exactamente 64 caracteres hexadecimales");
                }
                return trimmed.toLowerCase(Locale.ROOT);
            });
    }

    private <T> OptionalField<T> parseTriState(JsonNode root,
                                               String field,
                                               String typeErrorMessage,
                                               Function<String, T> converter) {
        if (!root.has(field)) {
            return OptionalField.omitted();
        }
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return OptionalField.clear();
        }
        if (!node.isTextual()) {
            throw new IllegalArgumentException(typeErrorMessage);
        }
        String trimmed = node.textValue().trim();
        if (trimmed.isEmpty()) {
            return OptionalField.clear();
        }
        return OptionalField.of(converter.apply(trimmed));
    }

    /**
     * TASK-77J: el archivo del proveído y su hash se conservan, eliminan o reemplazan juntos. Se rechaza cualquier
     * combinación parcial (uno omitido y el otro presente, o uno eliminado y el otro con valor), para que una
     * eliminación nunca deje un hash antiguo ni un reemplazo combine el archivo nuevo con el hash anterior.
     * Se aplica al registrar y, de nuevo, al aprobar (la aprobación vuelve a interpretar el payload persistido).
     */
    private static void validarProveidoComoUnidad(OptionalField<UUID> uuid, OptionalField<String> hash) {
        if (uuid.isPresent() != hash.isPresent()
                || (uuid.resolveAgainst(null) == null) != (hash.resolveAgainst(null) == null)) {
            throw new IllegalArgumentException(MENSAJE_PROVEIDO_INCOMPLETO);
        }
    }

    private <T> void putOptionalField(Map<String, Object> canonical,
                                      String field,
                                      OptionalField<T> optionalField,
                                      Function<T, Object> serializer) {
        if (optionalField instanceof OptionalField.Present<T> present) {
            T value = present.value();
            canonical.put(field, value != null ? serializer.apply(value) : null);
        }
    }

    private String serializar(Map<String, Object> canonical) {
        try {
            return strictMapper.writeValueAsString(canonical);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("No se pudo serializar datosPropuestos validados", ex);
        }
    }

    sealed interface OptionalField<T> permits OptionalField.Omitted, OptionalField.Present {
        record Omitted<T>() implements OptionalField<T> {}
        record Present<T>(T value) implements OptionalField<T> {}

        static <T> OptionalField<T> omitted() {
            return new Omitted<>();
        }

        static <T> OptionalField<T> clear() {
            return new Present<>(null);
        }

        static <T> OptionalField<T> of(T value) {
            return new Present<>(Objects.requireNonNull(value, "value no puede ser nulo"));
        }

        default boolean isPresent() {
            return this instanceof Present<T>;
        }

        default T resolveAgainst(T previousValue) {
            if (this instanceof Present<T> present) {
                return present.value();
            }
            return previousValue;
        }
    }

    /**
     * @param numeroDeposito ALTA_DEPOSITO: número propuesto. MODIFICACION_DEPOSITO: número verificado por el
     *                       solicitante (opcional, solo para contrastarlo con el depósito; no se persiste).
     */
    record ValidatedDepositoPayload(
        String canonicalJson,
        String numeroDeposito,
        Long idBeneficiario
    ) {}

    record AltaDepositoData(
        Long idExpediente,
        Long idBeneficiario,
        String numeroDeposito,
        String depositante,
        String moneda,
        BigDecimal monto,
        Instant fechaEmision,
        String organoJurisdiccional,
        String secretario,
        String demandante,
        String demandado,
        String motivoDeposito,
        UUID proveidoArchivoUuid,
        String proveidoHashSha256
    ) {}

    record ModificacionDepositoData(
        String organoJurisdiccional,
        String secretario,
        String demandante,
        String demandado,
        OptionalField<String> motivoDeposito,
        String motivoCambio,
        OptionalField<UUID> proveidoArchivoUuid,
        OptionalField<String> proveidoHashSha256
    ) {}
}
