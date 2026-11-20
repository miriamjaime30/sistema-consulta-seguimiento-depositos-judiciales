package pe.gob.pj.ayacucho.reports.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.reports.infrastructure.canonical.CanonicalizationResult;
import pe.gob.pj.ayacucho.reports.infrastructure.canonical.Rfc8785Canonicalizer;
import pe.gob.pj.ayacucho.reports.persistence.anomaly.AnomalyPersistenceService;
import pe.gob.pj.ayacucho.reports.persistence.anomaly.AnomalyRecord;
import pe.gob.pj.ayacucho.reports.persistence.candidate.CandidateRegistrationResult;
import pe.gob.pj.ayacucho.reports.persistence.candidate.CandidateRepository;
import pe.gob.pj.ayacucho.reports.persistence.fencing.LeaseAcquisitionResult;
import pe.gob.pj.ayacucho.reports.persistence.fencing.LeaseFencingRepository;
import pe.gob.pj.ayacucho.reports.security.OperatorContextHolder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Servicio central de orquestación transaccional de ingesta, deduplicación y fencing de eventos.
 * <p>
 * Implementa las reglas de TASK-JUD-06-E-02-IMPLEMENT-02 y TASK-JUD-06-E-02-FIX-01:
 * <ul>
 *   <li>Adquisición atómica de lease con fencing token monotónico.</li>
 *   <li>Deduplicación por event_id distinguiendo duplicado exacto vs colisión de identidad.</li>
 *   <li>Detección y persistencia durable de colisiones causales sin pérdida silenciosa.</li>
 *   <li>Persistencia de anomalías en frontera independiente {@code REQUIRES_NEW}.</li>
 *   <li>Aislamiento y restauración segura del {@link OperatorContextHolder} en bloque {@code finally}.</li>
 * </ul>
 * NOTA: NO implementa ni activa listener AMQP.
 */
@Service
public class EventIngestionService {

    private final LeaseFencingRepository leaseFencingRepository;
    private final CandidateRepository candidateRepository;
    private final AnomalyPersistenceService anomalyPersistenceService;
    private final Rfc8785Canonicalizer canonicalizer;
    private final OperatorContextHolder operatorContextHolder;

    public EventIngestionService(
            LeaseFencingRepository leaseFencingRepository,
            CandidateRepository candidateRepository,
            AnomalyPersistenceService anomalyPersistenceService,
            Rfc8785Canonicalizer canonicalizer,
            OperatorContextHolder operatorContextHolder
    ) {
        this.leaseFencingRepository = leaseFencingRepository;
        this.candidateRepository = candidateRepository;
        this.anomalyPersistenceService = anomalyPersistenceService;
        this.canonicalizer = canonicalizer;
        this.operatorContextHolder = operatorContextHolder;
    }

    /**
     * Procesa una trama recibida tomando el operador ambiental del {@link OperatorContextHolder} si existiera,
     * y garantizando que tras la ejecución el contexto ThreadLocal quede completamente restaurado/limpio.
     */
    @Transactional
    public IngestionResult ingerirEvento(
            byte[] rawMessageBytes,
            UUID eventIdDeclarado,
            String aggregateType,
            String aggregateId,
            Long aggregateVersion,
            String jsonPayload,
            OffsetDateTime receivedAt
    ) {
        UUID current = OperatorContextHolder.getOperator();
        try {
            return ingerirEvento(
                    rawMessageBytes,
                    eventIdDeclarado,
                    aggregateType,
                    aggregateId,
                    aggregateVersion,
                    jsonPayload,
                    receivedAt,
                    current
            );
        } finally {
            OperatorContextHolder.clear();
        }
    }

    /**
     * Procesa una trama recibida con especificación explícita del operador institucional.
     * Garantiza que el contexto anterior del hilo sea capturado y restaurado fielmente en el bloque {@code finally},
     * tanto en terminación exitosa como ante cualquier excepción, impidiendo contaminación cruzada en hilos reutilizados.
     */
    @Transactional
    public IngestionResult ingerirEvento(
            byte[] rawMessageBytes,
            UUID eventIdDeclarado,
            String aggregateType,
            String aggregateId,
            Long aggregateVersion,
            String jsonPayload,
            OffsetDateTime receivedAt,
            UUID operadorId
    ) {
        UUID previousOperator = OperatorContextHolder.getOperator();
        try {
            OperatorContextHolder.setOperator(operadorId);
            operatorContextHolder.applyCurrentOperatorToSession();
            return doIngerirEvento(
                    rawMessageBytes,
                    eventIdDeclarado,
                    aggregateType,
                    aggregateId,
                    aggregateVersion,
                    jsonPayload,
                    receivedAt,
                    operadorId
            );
        } finally {
            OperatorContextHolder.restore(previousOperator);
        }
    }

    private IngestionResult doIngerirEvento(
            byte[] rawMessageBytes,
            UUID eventIdDeclarado,
            String aggregateType,
            String aggregateId,
            Long aggregateVersion,
            String jsonPayload,
            OffsetDateTime receivedAt,
            UUID operadorId
    ) {
        OffsetDateTime timestampRecepcion = receivedAt != null ? receivedAt : OffsetDateTime.now(ZoneOffset.UTC);
        String rawSha256 = sha256Hex(rawMessageBytes);

        // 1. Canonización RFC 8785 si hay payload
        String canonicalHash = null;
        byte[] canonicalBytes = null;
        if (jsonPayload != null && !jsonPayload.isBlank()) {
            CanonicalizationResult canResult = canonicalizer.canonicalize(jsonPayload);
            canonicalBytes = canResult.getCanonicalBytes();
            canonicalHash = canResult.getSha256Hex();
        }

        // 2. Registro inmutable de la trama en inbox_recepcion_amqp
        long idRecepcion = leaseFencingRepository.registrarRecepcion(
                timestampRecepcion,
                eventIdDeclarado,
                rawMessageBytes,
                rawSha256,
                jsonPayload,
                canonicalBytes,
                canonicalHash,
                eventIdDeclarado != null && canonicalHash != null
        );

        if (eventIdDeclarado == null) {
            // Trama malformada sin event_id: registrar anomalía durable
            String idempotencyKey = "MALFORMED_NO_ID:" + rawSha256;
            AnomalyRecord anomalia = anomalyPersistenceService.registrarAnomaliaDurable(
                    idempotencyKey,
                    idRecepcion,
                    timestampRecepcion,
                    null,
                    null,
                    aggregateType,
                    aggregateId,
                    null,
                    aggregateVersion,
                    "MALFORMED_PAYLOAD",
                    "ALTA",
                    "MENSAJE",
                    rawMessageBytes,
                    "Trama AMQP recibida sin identificador de evento (event_id nulo)",
                    operadorId
            );
            return IngestionResult.anomalia(null, idRecepcion, anomalia.idAnomalia(), "Trama sin event_id declarada anómala");
        }

        // 3. Adquisición atómica de lease sobre inbox_deduplicacion
        LeaseAcquisitionResult leaseResult = leaseFencingRepository.adquirirLease(
                eventIdDeclarado,
                idRecepcion,
                timestampRecepcion,
                canonicalHash,
                60
        );

        // Caso A: Duplicado exacto reconocido
        if (leaseResult.isDuplicadoExacto()) {
            return IngestionResult.duplicado(eventIdDeclarado, idRecepcion);
        }

        // Caso B: Colisión de identidad (mismo event_id con diferente hash canónico)
        if (leaseResult.isColisionIdentidad()) {
            String idempotencyKey = "IDENTITY_COLLISION:" + eventIdDeclarado + ":" + rawSha256;
            AnomalyRecord anomalia = anomalyPersistenceService.registrarAnomaliaDurable(
                    idempotencyKey,
                    idRecepcion,
                    timestampRecepcion,
                    eventIdDeclarado,
                    null,
                    aggregateType,
                    aggregateId,
                    null,
                    aggregateVersion,
                    "COLISION_IDENTIDAD",
                    "CRITICA",
                    "EVENTO",
                    rawMessageBytes,
                    "Colisión de identidad: event_id duplicado con contenido y hash canónico divergente",
                    operadorId
            );
            return IngestionResult.anomalia(eventIdDeclarado, idRecepcion, anomalia.idAnomalia(), "Colisión de identidad detectada");
        }

        // Bloqueado o límite de intentos excedido
        if (leaseResult.isBloqueadoActivo()) {
            return IngestionResult.conflicto(eventIdDeclarado, idRecepcion, "Evento en procesamiento activo bajo otro lease");
        }

        if (leaseResult.isMaxIntentosExcedido()) {
            String idempotencyKey = "MAX_RETRIES:" + eventIdDeclarado;
            AnomalyRecord anomalia = anomalyPersistenceService.registrarAnomaliaDurable(
                    idempotencyKey,
                    idRecepcion,
                    timestampRecepcion,
                    eventIdDeclarado,
                    null,
                    aggregateType,
                    aggregateId,
                    null,
                    aggregateVersion,
                    "REINTENTOS_AGOTADOS",
                    "ALTA",
                    "EVENTO",
                    rawMessageBytes,
                    "Se agotó el límite máximo de 5 intentos para procesar el evento",
                    operadorId
            );
            return IngestionResult.anomalia(eventIdDeclarado, idRecepcion, anomalia.idAnomalia(), "Límite de 5 intentos excedido");
        }

        // 4. Transición a VALIDADO con fencing
        boolean transitionVal = leaseFencingRepository.transicionarInbox(
                eventIdDeclarado,
                leaseResult.leaseToken(),
                leaseResult.fenceVersion(),
                "RESERVADO",
                "VALIDADO",
                canonicalHash
        );

        if (!transitionVal) {
            return IngestionResult.conflicto(eventIdDeclarado, idRecepcion, "Fencing conflict al transicionar a VALIDADO");
        }

        // 5. Registro de candidato y detección de colisión causal
        if (aggregateType != null && aggregateId != null && aggregateVersion != null) {
            CandidateRegistrationResult candResult = candidateRepository.registrarCandidato(
                    eventIdDeclarado,
                    aggregateType,
                    aggregateId,
                    aggregateVersion,
                    jsonPayload != null ? jsonPayload : "{}",
                    canonicalHash != null ? canonicalHash : "0".repeat(64),
                    rawMessageBytes.length
            );

            if (candResult.isColisionCausal()) {
                // Conflicto causal: misma versión de agregado ocupada por otro evento
                String idempotencyKey = "CAUSAL_COLLISION:" + aggregateType + ":" + aggregateId + ":" + aggregateVersion + ":" + eventIdDeclarado;
                AnomalyRecord anomalia = anomalyPersistenceService.registrarAnomaliaDurable(
                        idempotencyKey,
                        idRecepcion,
                        timestampRecepcion,
                        eventIdDeclarado,
                        null,
                        aggregateType,
                        aggregateId,
                        aggregateVersion,
                        aggregateVersion,
                        "CONFLICTO_CAUSAL_VERSION",
                        "CRITICA",
                        "AGREGADO",
                        rawMessageBytes,
                        "Colisión causal: la versión " + aggregateVersion + " de " + aggregateType + "/" + aggregateId + " ya fue ocupada por otro evento",
                        operadorId
                );

                leaseFencingRepository.transicionarInbox(
                        eventIdDeclarado,
                        leaseResult.leaseToken(),
                        leaseResult.fenceVersion(),
                        "VALIDADO",
                        "ANOMALO",
                        canonicalHash
                );

                return IngestionResult.anomalia(eventIdDeclarado, idRecepcion, anomalia.idAnomalia(), "Colisión causal detectada y aislada");
            }

            // 6. Transición a EN_PROCESO y confirmación a PROCESADO
            leaseFencingRepository.transicionarInbox(
                    eventIdDeclarado,
                    leaseResult.leaseToken(),
                    leaseResult.fenceVersion(),
                    "VALIDADO",
                    "EN_PROCESO",
                    canonicalHash
            );

            boolean confirmed = leaseFencingRepository.confirmarEvento(
                    eventIdDeclarado,
                    leaseResult.leaseToken(),
                    leaseResult.fenceVersion()
            );

            if (!confirmed) {
                return IngestionResult.conflicto(eventIdDeclarado, idRecepcion, "Fencing conflict al confirmar evento");
            }

            return IngestionResult.procesado(eventIdDeclarado, idRecepcion, candResult.idCandidato());
        }

        // Sin agregado, confirmar como PROCESADO directo
        leaseFencingRepository.confirmarEvento(eventIdDeclarado, leaseResult.leaseToken(), leaseResult.fenceVersion());
        return IngestionResult.procesado(eventIdDeclarado, idRecepcion, 0L);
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
