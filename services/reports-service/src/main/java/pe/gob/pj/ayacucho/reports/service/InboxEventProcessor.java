package pe.gob.pj.ayacucho.reports.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteEventPayload;
import pe.gob.pj.ayacucho.reports.dto.JudicialEventEnvelope;
import pe.gob.pj.ayacucho.reports.infrastructure.backoff.FullJitterBackoff;
import pe.gob.pj.ayacucho.reports.infrastructure.canonical.CanonicalizationResult;
import pe.gob.pj.ayacucho.reports.infrastructure.canonical.Rfc8785Canonicalizer;
import pe.gob.pj.ayacucho.reports.persistence.anomaly.AnomalyPersistenceService;
import pe.gob.pj.ayacucho.reports.persistence.candidate.CandidateRegistrationResult;
import pe.gob.pj.ayacucho.reports.persistence.candidate.CandidateRepository;
import pe.gob.pj.ayacucho.reports.persistence.dlq.DlqOutboxRepository;
import pe.gob.pj.ayacucho.reports.persistence.fencing.LeaseAcquisitionResult;
import pe.gob.pj.ayacucho.reports.persistence.fencing.LeaseFencingRepository;
import pe.gob.pj.ayacucho.reports.persistence.inbox.InboxClaimRecord;
import pe.gob.pj.ayacucho.reports.persistence.inbox.InboxDurableRepository;
import pe.gob.pj.ayacucho.reports.persistence.inbox.OrphanReceptionRecord;
import pe.gob.pj.ayacucho.reports.persistence.inbox.TransientFailureResult;
import pe.gob.pj.ayacucho.reports.security.OperatorContextHolder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;

/**
 * Procesador central de tramas AMQP y eventos del Inbox.
 * Implementa de manera rigurosa la separación de fronteras transaccionales:
 * <ul>
 *   <li>TX-1 (REQUIRES_NEW): Persistencia incondicional e inmutable de la trama binaria cruda.</li>
 *   <li>TX-2: Validación de contrato ECST V2, canonización RFC 8785, adquisición de lease,
 *       control de versiones monotónicas, detección de anomalías y confirmación.</li>
 *   <li>TX-3 (REQUIRES_NEW): Persistencia de fallos transitorios con Full Jitter,
 *       o registro de anomalías terminales en DLQ Outbox cuando se exceden intentos o reglas.</li>
 * </ul>
 */
@Service
public class InboxEventProcessor {

    private static final Logger log = LoggerFactory.getLogger(InboxEventProcessor.class);

    public static final long IEEE754_MAX_SAFE_INTEGER = 9007199254740991L;
    public static final long IEEE754_MIN_SAFE_INTEGER = 1L;

    private final InboxDurableRepository inboxDurableRepository;
    private final LeaseFencingRepository leaseFencingRepository;
    private final CandidateRepository candidateRepository;
    private final AnomalyPersistenceService anomalyPersistenceService;
    private final DlqOutboxRepository dlqOutboxRepository;
    private final FullJitterBackoff fullJitterBackoff;
    private final Rfc8785Canonicalizer canonicalizer;
    private final ObjectMapper objectMapper;
    private final Validator validator;

    @Value("${app.rabbitmq.dlx:scs.judicial.expediente.dlx}")
    private String dlxName;

    @Value("${app.rabbitmq.dlq-routing-key:judicial.expediente.dlq}")
    private String dlqRoutingKey;

    public InboxEventProcessor(
            InboxDurableRepository inboxDurableRepository,
            LeaseFencingRepository leaseFencingRepository,
            CandidateRepository candidateRepository,
            AnomalyPersistenceService anomalyPersistenceService,
            DlqOutboxRepository dlqOutboxRepository,
            FullJitterBackoff fullJitterBackoff,
            Rfc8785Canonicalizer canonicalizer,
            ObjectMapper objectMapper,
            Validator validator
    ) {
        this.inboxDurableRepository = inboxDurableRepository;
        this.leaseFencingRepository = leaseFencingRepository;
        this.candidateRepository = candidateRepository;
        this.anomalyPersistenceService = anomalyPersistenceService;
        this.dlqOutboxRepository = dlqOutboxRepository;
        this.fullJitterBackoff = fullJitterBackoff;
        this.canonicalizer = canonicalizer;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    /**
     * TX-1 (REQUIRES_NEW): Persiste la trama binaria recibida de RabbitMQ antes de
     * cualquier procesamiento de negocio. Si esta transacción falla, el consumidor
     * ejecuta basicNack(requeue=true).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long persistirRecepcionTx1(
            byte[] rawMessageBytes,
            String routingKey,
            String messageId,
            OffsetDateTime receivedAt
    ) {
        String rawSha256 = sha256Hex(rawMessageBytes);
        UUID eventIdDeclarado = intentarExtraerEventId(rawMessageBytes);

        return inboxDurableRepository.registrarRecepcionV6(
                receivedAt != null ? receivedAt : OffsetDateTime.now(ZoneOffset.UTC),
                eventIdDeclarado,
                rawMessageBytes,
                rawSha256,
                null,
                null,
                null,
                false,
                routingKey,
                messageId
        );
    }

    /**
     * TX-2: Orquesta la validación, canonización, control de concurrencia y confirmación del evento.
     */
    @Transactional
    public ProcessingOutcome procesarEventoTx2(
            long idRecepcion,
            byte[] rawMessageBytes,
            String routingKey
    ) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String rawSha256 = sha256Hex(rawMessageBytes);
        UUID operadorId = OperatorContextHolder.getOperator();

        // 1. Parsing y validación de JSON
        JudicialEventEnvelope envelope;
        String jsonPayloadString;
        try {
            envelope = objectMapper.readValue(rawMessageBytes, JudicialEventEnvelope.class);
            Set<ConstraintViolation<JudicialEventEnvelope>> violations = validator.validate(envelope);
            if (!violations.isEmpty()) {
                StringBuilder errorMsg = new StringBuilder("Violación de restricciones ECST V2: ");
                for (ConstraintViolation<JudicialEventEnvelope> v : violations) {
                    errorMsg.append(v.getPropertyPath()).append(" ").append(v.getMessage()).append("; ");
                }
                return registrarAnomaliaTerminal(
                        "SCHEMA_VIOLATION:" + (envelope.getEventId() != null ? envelope.getEventId() : rawSha256),
                        idRecepcion,
                        envelope.getEventId(),
                        envelope.getCorrelationId(),
                        envelope.getAggregateType(),
                        envelope.getAggregateId(),
                        envelope.getAggregateVersion(),
                        "VIOLACION_SCHEMA_ECST",
                        "ALTA",
                        "EVENTO",
                        rawMessageBytes,
                        errorMsg.toString(),
                        operadorId
                );
            }

            // Validar límites IEEE-754 en agregado y payload
            if (envelope.getAggregateVersion() != null &&
                    (envelope.getAggregateVersion() < IEEE754_MIN_SAFE_INTEGER || envelope.getAggregateVersion() > IEEE754_MAX_SAFE_INTEGER)) {
                return registrarAnomaliaTerminal(
                        "IEEE754_OUT_OF_RANGE:" + envelope.getEventId(),
                        idRecepcion,
                        envelope.getEventId(),
                        envelope.getCorrelationId(),
                        envelope.getAggregateType(),
                        envelope.getAggregateId(),
                        envelope.getAggregateVersion(),
                        "DESBORDAMIENTO_IEEE754",
                        "CRITICA",
                        "EVENTO",
                        rawMessageBytes,
                        "aggregateVersion fuera del rango seguro IEEE-754 [1, 9007199254740991]: " + envelope.getAggregateVersion(),
                        operadorId
                );
            }

            ExpedienteEventPayload payload = envelope.getPayload();
            if (payload != null) {
                if (payload.expedienteId() != null &&
                        (payload.expedienteId() < IEEE754_MIN_SAFE_INTEGER || payload.expedienteId() > IEEE754_MAX_SAFE_INTEGER)) {
                    return registrarAnomaliaTerminal(
                            "IEEE754_PAYLOAD_EXPEDIENTE_ID:" + envelope.getEventId(),
                            idRecepcion,
                            envelope.getEventId(),
                            envelope.getCorrelationId(),
                            envelope.getAggregateType(),
                            envelope.getAggregateId(),
                            envelope.getAggregateVersion(),
                            "DESBORDAMIENTO_IEEE754",
                            "CRITICA",
                            "EVENTO",
                            rawMessageBytes,
                            "expedienteId en payload fuera del rango seguro IEEE-754: " + payload.expedienteId(),
                            operadorId
                    );
                }
                if (payload.versionAgregado() != null &&
                        (payload.versionAgregado() < IEEE754_MIN_SAFE_INTEGER || payload.versionAgregado() > IEEE754_MAX_SAFE_INTEGER)) {
                    return registrarAnomaliaTerminal(
                            "IEEE754_PAYLOAD_VERSION:" + envelope.getEventId(),
                            idRecepcion,
                            envelope.getEventId(),
                            envelope.getCorrelationId(),
                            envelope.getAggregateType(),
                            envelope.getAggregateId(),
                            envelope.getAggregateVersion(),
                            "DESBORDAMIENTO_IEEE754",
                            "CRITICA",
                            "EVENTO",
                            rawMessageBytes,
                            "versionAgregado en payload fuera del rango seguro IEEE-754: " + payload.versionAgregado(),
                            operadorId
                    );
                }
            }

            JsonNode rootNode = objectMapper.readTree(rawMessageBytes);
            JsonNode payloadNode = rootNode.get("payload");
            jsonPayloadString = payloadNode != null ? objectMapper.writeValueAsString(payloadNode) : "{}";

        } catch (Exception e) {
            String errorMsg = e.getMessage() != null ? e.getMessage() : "Error de deserialización";
            String rootMsg = e.getCause() != null && e.getCause().getMessage() != null ? e.getCause().getMessage() : errorMsg;
            boolean isIeeeOverflow = errorMsg.contains("rango seguro") || rootMsg.contains("rango seguro") ||
                    errorMsg.contains("IEEE-754") || rootMsg.contains("IEEE-754") ||
                    errorMsg.contains("9007199254740991") || rootMsg.contains("9007199254740991");

            UUID eventIdExtraido = intentarExtraerEventId(rawMessageBytes);
            String tipoAnomalia = isIeeeOverflow ? "DESBORDAMIENTO_IEEE754" : "MALFORMED_PAYLOAD";
            String severidad = isIeeeOverflow ? "CRITICA" : "ALTA";
            String alcance = isIeeeOverflow ? "EVENTO" : "MENSAJE";
            String idempotencyKey = (isIeeeOverflow ? "IEEE754_OVERFLOW:" : "MALFORMED_JSON:") + (eventIdExtraido != null ? eventIdExtraido : rawSha256);

            log.warn("Error en recepción ID {}: tipo={}, desc={}", idRecepcion, tipoAnomalia, rootMsg);
            return registrarAnomaliaTerminal(
                    idempotencyKey,
                    idRecepcion,
                    eventIdExtraido,
                    null,
                    "EXPEDIENTE",
                    null,
                    null,
                    tipoAnomalia,
                    severidad,
                    alcance,
                    rawMessageBytes,
                    "Trama AMQP o payload con error: " + rootMsg,
                    operadorId
            );
        }

        UUID eventId = envelope.getEventId();

        // 2. Canonización RFC 8785
        CanonicalizationResult canResult = canonicalizer.canonicalize(jsonPayloadString);
        String canonicalHash = canResult.getSha256Hex();

        // 3. Adquisición atómica de Lease con fencing
        LeaseAcquisitionResult lease = leaseFencingRepository.adquirirLease(
                eventId,
                idRecepcion,
                now,
                canonicalHash,
                60
        );

        if (lease.isDuplicadoExacto()) {
            log.info("Duplicado exacto detectado para eventId {}", eventId);
            inboxDurableRepository.actualizarEstadoRecepcion(idRecepcion, "PROCESADO");
            return ProcessingOutcome.DUPLICADO_EXACTO;
        }

        if (lease.isColisionIdentidad()) {
            log.warn("Colisión de identidad para eventId {}: mismo UUID con contenido distinto", eventId);
            return registrarAnomaliaTerminal(
                    "IDENTITY_COLLISION:" + eventId + ":" + rawSha256,
                    idRecepcion,
                    eventId,
                    envelope.getCorrelationId(),
                    envelope.getAggregateType(),
                    envelope.getAggregateId(),
                    envelope.getAggregateVersion(),
                    "COLISION_IDENTIDAD",
                    "CRITICA",
                    "EVENTO",
                    rawMessageBytes,
                    "Colisión de identidad: eventId duplicado con hash canónico divergente",
                    operadorId
            );
        }

        if (lease.isBloqueadoActivo()) {
            log.info("Evento {} bloqueado bajo procesamiento activo por otro lease", eventId);
            return ProcessingOutcome.BLOQUEADO_ACTIVO;
        }

        if (lease.isMaxIntentosExcedido()) {
            log.error("Evento {} excedió el límite máximo de 5 intentos", eventId);
            return registrarAnomaliaTerminal(
                    "MAX_RETRIES:" + eventId,
                    idRecepcion,
                    eventId,
                    envelope.getCorrelationId(),
                    envelope.getAggregateType(),
                    envelope.getAggregateId(),
                    envelope.getAggregateVersion(),
                    "REINTENTOS_AGOTADOS",
                    "ALTA",
                    "EVENTO",
                    rawMessageBytes,
                    "Se agotó el límite máximo de 5 intentos para procesar el evento",
                    operadorId
            );
        }

        // 4. Transición a VALIDADO
        boolean transValidado = leaseFencingRepository.transicionarInbox(
                eventId,
                lease.leaseToken(),
                lease.fenceVersion(),
                "RESERVADO",
                "VALIDADO",
                canonicalHash
        );
        if (!transValidado) {
            throw new IllegalStateException("Conflicto de fencing al transicionar a VALIDADO para eventId " + eventId);
        }

        // 5. Registro de Candidato y detección de colisión causal
        CandidateRegistrationResult candResult = candidateRepository.registrarCandidato(
                eventId,
                envelope.getAggregateType(),
                envelope.getAggregateId(),
                envelope.getAggregateVersion(),
                jsonPayloadString,
                canonicalHash,
                rawMessageBytes.length
        );

        if (candResult.isColisionCausal()) {
            log.warn("Colisión causal detectada para agregado {}/{} versión {}",
                    envelope.getAggregateType(), envelope.getAggregateId(), envelope.getAggregateVersion());

            leaseFencingRepository.transicionarInbox(
                    eventId,
                    lease.leaseToken(),
                    lease.fenceVersion(),
                    "VALIDADO",
                    "ANOMALO",
                    canonicalHash
            );

            return registrarAnomaliaTerminal(
                    "CAUSAL_COLLISION:" + envelope.getAggregateType() + ":" + envelope.getAggregateId() + ":" + envelope.getAggregateVersion() + ":" + eventId,
                    idRecepcion,
                    eventId,
                    envelope.getCorrelationId(),
                    envelope.getAggregateType(),
                    envelope.getAggregateId(),
                    envelope.getAggregateVersion(),
                    "CONFLICTO_CAUSAL_VERSION",
                    "CRITICA",
                    "AGREGADO",
                    rawMessageBytes,
                    "Colisión causal: la versión " + envelope.getAggregateVersion() + " ya fue registrada por otro evento",
                    operadorId
            );
        }

        // 6. Transición a EN_PROCESO y confirmación definitiva a PROCESADO
        leaseFencingRepository.transicionarInbox(
                eventId,
                lease.leaseToken(),
                lease.fenceVersion(),
                "VALIDADO",
                "EN_PROCESO",
                canonicalHash
        );

        boolean confirmado = leaseFencingRepository.confirmarEvento(eventId, lease.leaseToken(), lease.fenceVersion());
        if (!confirmado) {
            throw new IllegalStateException("Conflicto de fencing al confirmar evento " + eventId);
        }

        inboxDurableRepository.actualizarEstadoRecepcion(idRecepcion, "PROCESADO");
        log.info("Evento {} procesado exitosamente en Inbox", eventId);
        return ProcessingOutcome.PROCESADO;
    }

    /**
     * TX-3 (REQUIRES_NEW): Registra un fallo transitorio con Full Jitter tras el rollback de TX-2.
     * Si los intentos alcanzan 5, se genera el registro terminal en DLQ Outbox.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void registrarFalloTransitorioTx3(
            UUID eventId,
            UUID leaseToken,
            long fenceVersion,
            int intentosPrevios,
            String errorMsg,
            long idRecepcion,
            byte[] rawMessageBytes
    ) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int retryIndex = Math.max(0, Math.min(intentosPrevios, FullJitterBackoff.MAX_REINTENTOS_ADICIONALES - 1));
        OffsetDateTime proximoIntento = fullJitterBackoff.calcularProximoIntento(retryIndex, now);

        TransientFailureResult resultado = inboxDurableRepository.registrarFalloTransitorio(
                eventId,
                leaseToken,
                fenceVersion,
                proximoIntento,
                errorMsg
        );

        if (resultado.isMaxIntentosExcedido()) {
            log.error("Evento {} alcanzó límite de 5 intentos en TX-3. Enviando a DLQ Outbox", eventId);
            String idempotencyKey = "MAX_RETRIES:" + eventId;
            dlqOutboxRepository.registrarDlqOutbox(
                    idempotencyKey,
                    eventId,
                    idRecepcion,
                    dlxName,
                    dlqRoutingKey,
                    rawMessageBytes,
                    "Agotados 5 intentos de procesamiento: " + errorMsg,
                    5
            );
            inboxDurableRepository.actualizarEstadoRecepcion(idRecepcion, "ANOMALO");
        } else {
            log.info("Fallo transitorio registrado para eventId {}. Intento {}/5 programado para {}",
                    eventId, resultado.intentos(), proximoIntento);
        }
    }

    /**
     * Procesa una recepción huérfana recuperada por el Sweeper.
     */
    @Transactional
    public ProcessingOutcome procesarRecepcionHuerfana(OrphanReceptionRecord orphan) {
        return procesarEventoTx2(orphan.idRecepcion(), orphan.rawMessageBytes(), null);
    }

    /**
     * Procesa un reintento reclamado por el Sweeper con un lease y fencing ya reservados.
     */
    @Transactional
    public ProcessingOutcome procesarReintentoReclamado(InboxClaimRecord claim) {
        UUID eventId = claim.eventId();
        long idRecepcion = claim.idRecepcion();
        byte[] rawMessageBytes = claim.rawMessageBytes();
        UUID operadorId = OperatorContextHolder.getOperator();

        JudicialEventEnvelope envelope;
        String jsonPayloadString;
        try {
            envelope = objectMapper.readValue(rawMessageBytes, JudicialEventEnvelope.class);
            JsonNode rootNode = objectMapper.readTree(rawMessageBytes);
            JsonNode payloadNode = rootNode.get("payload");
            jsonPayloadString = payloadNode != null ? objectMapper.writeValueAsString(payloadNode) : "{}";
        } catch (Exception e) {
            return registrarAnomaliaTerminal(
                    "MALFORMED_RETRY:" + eventId,
                    idRecepcion,
                    eventId,
                    null,
                    "EXPEDIENTE",
                    null,
                    null,
                    "MALFORMED_PAYLOAD",
                    "ALTA",
                    "EVENTO",
                    rawMessageBytes,
                    "Error al deserializar trama en reintento: " + e.getMessage(),
                    operadorId
            );
        }

        // Canonización RFC 8785
        CanonicalizationResult canResult = canonicalizer.canonicalize(jsonPayloadString);
        String canonicalHash = canResult.getSha256Hex();

        // Transición a VALIDADO con el lease y fence actuales
        boolean transValidado = leaseFencingRepository.transicionarInbox(
                eventId,
                claim.leaseToken(),
                claim.fenceVersion(),
                "RESERVADO",
                "VALIDADO",
                canonicalHash
        );
        if (!transValidado) {
            log.warn("Conflicto de fencing en reintento de eventId {}", eventId);
            return ProcessingOutcome.FALLO_TRANSITORIO;
        }

        // Registro de candidato
        CandidateRegistrationResult candResult = candidateRepository.registrarCandidato(
                eventId,
                envelope.getAggregateType(),
                envelope.getAggregateId(),
                envelope.getAggregateVersion(),
                jsonPayloadString,
                canonicalHash,
                rawMessageBytes.length
        );

        if (candResult.isColisionCausal()) {
            leaseFencingRepository.transicionarInbox(
                    eventId,
                    claim.leaseToken(),
                    claim.fenceVersion(),
                    "VALIDADO",
                    "ANOMALO",
                    canonicalHash
            );
            return registrarAnomaliaTerminal(
                    "CAUSAL_COLLISION:" + envelope.getAggregateType() + ":" + envelope.getAggregateId() + ":" + envelope.getAggregateVersion() + ":" + eventId,
                    idRecepcion,
                    eventId,
                    envelope.getCorrelationId(),
                    envelope.getAggregateType(),
                    envelope.getAggregateId(),
                    envelope.getAggregateVersion(),
                    "CONFLICTO_CAUSAL_VERSION",
                    "CRITICA",
                    "AGREGADO",
                    rawMessageBytes,
                    "Colisión causal detectada durante reintento",
                    operadorId
            );
        }

        // Transición a EN_PROCESO y confirmación definitiva
        leaseFencingRepository.transicionarInbox(
                eventId,
                claim.leaseToken(),
                claim.fenceVersion(),
                "VALIDADO",
                "EN_PROCESO",
                canonicalHash
        );

        boolean confirmado = leaseFencingRepository.confirmarEvento(eventId, claim.leaseToken(), claim.fenceVersion());
        if (!confirmado) {
            log.warn("Conflicto de fencing al confirmar reintento para eventId {}", eventId);
            return ProcessingOutcome.FALLO_TRANSITORIO;
        }

        inboxDurableRepository.actualizarEstadoRecepcion(idRecepcion, "PROCESADO");
        log.info("Reintento completado con éxito para eventId {}", eventId);
        return ProcessingOutcome.PROCESADO;
    }

    private ProcessingOutcome registrarAnomaliaTerminal(
            String idempotencyKey,
            long idRecepcion,
            UUID eventId,
            UUID correlationId,
            String aggregateType,
            String aggregateId,
            Long aggregateVersion,
            String tipoAnomalia,
            String severidad,
            String alcanceAnomalia,
            byte[] rawMessageBytes,
            String descripcionError,
            UUID operadorId
    ) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        // 1. Registro en anomalia_evento (independiente REQUIRES_NEW)
        anomalyPersistenceService.registrarAnomaliaDurable(
                idempotencyKey,
                idRecepcion,
                now,
                eventId,
                correlationId,
                aggregateType,
                aggregateId,
                aggregateVersion,
                aggregateVersion,
                tipoAnomalia,
                severidad,
                alcanceAnomalia,
                rawMessageBytes,
                descripcionError,
                operadorId
        );

        // 2. Registro en inbox_dlq_outbox para publicación durable a DLQ
        dlqOutboxRepository.registrarDlqOutbox(
                idempotencyKey,
                eventId,
                idRecepcion,
                dlxName,
                dlqRoutingKey,
                rawMessageBytes,
                descripcionError,
                1
        );

        // 3. Marcar recepción como ANOMALO
        inboxDurableRepository.actualizarEstadoRecepcion(idRecepcion, "ANOMALO");

        return ProcessingOutcome.ANOMALIA_TERMINAL;
    }

    private static UUID intentarExtraerEventId(byte[] bytes) {
        try {
            String json = new String(bytes, StandardCharsets.UTF_8);
            int idx = json.indexOf("\"eventId\"");
            if (idx == -1) return null;
            int colonIdx = json.indexOf(':', idx);
            if (colonIdx == -1) return null;
            int firstQuote = json.indexOf('"', colonIdx);
            if (firstQuote == -1) return null;
            int secondQuote = json.indexOf('"', firstQuote + 1);
            if (secondQuote == -1) return null;
            String uuidStr = json.substring(firstQuote + 1, secondQuote).trim();
            return UUID.fromString(uuidStr);
        } catch (Exception e) {
            return null;
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo SHA-256 no disponible", e);
        }
    }
}
