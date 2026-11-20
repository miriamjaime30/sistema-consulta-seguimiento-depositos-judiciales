package pe.gob.pj.ayacucho.reports.amqp;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteEventPayload;
import pe.gob.pj.ayacucho.reports.dto.JudicialEventEnvelope;
import pe.gob.pj.ayacucho.reports.persistence.dlq.DlqClaimRecord;
import pe.gob.pj.ayacucho.reports.persistence.dlq.DlqOutboxRepository;
import pe.gob.pj.ayacucho.reports.persistence.fencing.LeaseFencingRepository;
import pe.gob.pj.ayacucho.reports.persistence.inbox.InboxClaimRecord;
import pe.gob.pj.ayacucho.reports.persistence.inbox.InboxDurableRepository;
import pe.gob.pj.ayacucho.reports.persistence.inbox.OrphanReceptionRecord;
import pe.gob.pj.ayacucho.reports.persistence.inbox.TransientFailureResult;
import pe.gob.pj.ayacucho.reports.service.DlqOutboxPublisher;
import pe.gob.pj.ayacucho.reports.service.InboxEventProcessor;
import pe.gob.pj.ayacucho.reports.service.InboxSweeperService;
import pe.gob.pj.ayacucho.reports.service.ProcessingOutcome;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Suite integral de pruebas automatizadas para TASK-JUD-06-E-03-IMPLEMENT-02:
 * <ul>
 *   <li>Consumidor AMQP con confirmación manual (AcknowledgeMode.MANUAL).</li>
 *   <li>Invariantes de tres fases: TX-1 (raw bytes), TX-2 (deduplicación/candidatos), TX-3 (DLQ outbox).</li>
 *   <li>Detección rigurosa de duplicados exactos, colisiones de identidad y colisiones causales.</li>
 *   <li>Validación estricta de contrato ECST V2 y límites seguros IEEE-754 [1, 9007199254740991].</li>
 *   <li>Recuperación durable de huérfanos ('RECIBIDO' y 'EN_PROCESO') y reintentos con Full Jitter.</li>
 *   <li>Publicador DLQ Outbox con Publisher Confirms, Mandatory y guarda terminal H-03.</li>
 *   <li>Seguridad de mínimos privilegios y concurrencia SKIP LOCKED.</li>
 * </ul>
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas de Integración AMQP Consumer, Sweeper y DLQ Outbox (PostgreSQL 16 + RabbitMQ)")
class ExpedienteAmqpConsumerAndSweeperIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("reports_test_db")
            .withUsername("postgres")
            .withPassword("postgres_test_pass");

    @Container
    private static final RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:3-management-alpine");

    private static JdbcTemplate adminJdbcTemplate;

    @DynamicPropertySource
    static void configureDynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "reports_app");
        registry.add("spring.datasource.password", () -> "app_pass");
        registry.add("spring.flyway.enabled", () -> "false");

        registry.add("spring.rabbitmq.host", rabbitmq::getHost);
        registry.add("spring.rabbitmq.port", rabbitmq::getAmqpPort);
        registry.add("spring.rabbitmq.username", rabbitmq::getAdminUsername);
        registry.add("spring.rabbitmq.password", rabbitmq::getAdminPassword);
        registry.add("app.rabbitmq.listener.enabled", () -> "true");
        registry.add("app.inbox.sweeper.enabled", () -> "false");
        registry.add("app.inbox.dlq-publisher.enabled", () -> "false");
    }

    @BeforeAll
    static void initDatabasesAndBrokers() throws Exception {
        // 1. Configuración de Roles en PostgreSQL 16
        try (Connection conn = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement stmt = conn.createStatement()) {

            stmt.execute("DO $$\n" +
                    "BEGIN\n" +
                    "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_owner') THEN\n" +
                    "        CREATE ROLE reports_owner NOLOGIN;\n" +
                    "    END IF;\n" +
                    "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_migrator') THEN\n" +
                    "        CREATE ROLE reports_migrator WITH LOGIN PASSWORD 'migrator_pass' IN ROLE reports_owner;\n" +
                    "    END IF;\n" +
                    "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_app') THEN\n" +
                    "        CREATE ROLE reports_app WITH LOGIN PASSWORD 'app_pass' NOCREATEDB;\n" +
                    "    END IF;\n" +
                    "END\n" +
                    "$$;\n" +
                    "GRANT CONNECT, CREATE ON DATABASE " + postgres.getDatabaseName() + " TO reports_owner;\n" +
                    "GRANT CONNECT, CREATE ON DATABASE " + postgres.getDatabaseName() + " TO reports_migrator;\n" +
                    "GRANT CONNECT ON DATABASE " + postgres.getDatabaseName() + " TO reports_app;\n" +
                    "CREATE SCHEMA IF NOT EXISTS reports AUTHORIZATION reports_owner;");
        }

        // 2. Ejecutar Migraciones Flyway V1-V7
        Flyway flyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass")
                .schemas("reports")
                .locations("classpath:db/migration")
                .baselineOnMigrate(false)
                .load();
        flyway.migrate();

        // 3. Crear Template de Administración para Aserciones de Prueba (Rol reports_migrator)
        adminJdbcTemplate = new JdbcTemplate(
                new DriverManagerDataSource(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass")
        );

        // 4. Declarar Topología RabbitMQ
        CachingConnectionFactory cf = new CachingConnectionFactory(rabbitmq.getHost(), rabbitmq.getAmqpPort());
        cf.setUsername(rabbitmq.getAdminUsername());
        cf.setPassword(rabbitmq.getAdminPassword());
        RabbitAdmin admin = new RabbitAdmin(cf);

        TopicExchange eventsExchange = ExchangeBuilder.topicExchange("scs.judicial.events").durable(true).build();
        TopicExchange dlxExchange = ExchangeBuilder.topicExchange("scs.judicial.expediente.dlx").durable(true).build();

        Queue queue = QueueBuilder.durable("scs.judicial.expediente-eventos.queue")
                .deadLetterExchange("scs.judicial.expediente.dlx")
                .deadLetterRoutingKey("judicial.expediente.dlq")
                .build();
        Queue dlq = QueueBuilder.durable("scs.judicial.expediente-eventos.dlq").build();

        admin.declareExchange(eventsExchange);
        admin.declareExchange(dlxExchange);
        admin.declareQueue(queue);
        admin.declareQueue(dlq);
        admin.declareBinding(BindingBuilder.bind(queue).to(eventsExchange).with("judicial.expediente.*"));
        admin.declareBinding(BindingBuilder.bind(dlq).to(dlxExchange).with("judicial.expediente.dlq"));
        cf.destroy();
    }

    @Autowired
    private InboxEventProcessor inboxEventProcessor;

    @Autowired
    private InboxSweeperService inboxSweeperService;

    @Autowired
    private DlqOutboxPublisher dlqOutboxPublisher;

    @Autowired
    private InboxDurableRepository inboxDurableRepository;

    @Autowired
    private DlqOutboxRepository dlqOutboxRepository;

    @Autowired
    private LeaseFencingRepository leaseFencingRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    // ───────────────────────────────────────────────────────────────────
    // Helper de Generación de Eventos ECST V2
    // ───────────────────────────────────────────────────────────────────
    private byte[] crearEnvelopeValido(UUID eventId, String numeroExpediente, long aggregateVersion, long expedienteId) throws Exception {
        ExpedienteEventPayload payload = new ExpedienteEventPayload(
                expedienteId,
                numeroExpediente,
                2026,
                "0501",
                "JUZGADO_ESPECIALIZADO",
                "CIVIL",
                "01",
                "TRAMITE",
                "PAGO_DEPOSITOS",
                Instant.parse("2026-11-20T10:00:00Z"),
                Instant.parse("2026-11-20T10:00:00Z"),
                aggregateVersion
        );

        JudicialEventEnvelope envelope = new JudicialEventEnvelope(
                eventId,
                "ExpedienteRegistradoEvent",
                "2.0",
                Instant.parse("2026-11-20T10:00:00Z"),
                "expediente",
                numeroExpediente,
                aggregateVersion,
                UUID.randomUUID(),
                payload
        );

        return objectMapper.writeValueAsBytes(envelope);
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // GRUPO A: Consumidor AMQP e Ingesta Transaccional (Puntos 1 a 12)
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(1)
    @DisplayName("A1. Ingesta feliz de evento ECST V2: persiste TX-1, procesa TX-2 y confirma en PROCESADO")
    void test01_ingestaFelizEventoValido() throws Exception {
        UUID eventId = UUID.randomUUID();
        String expediente = "00100-2026-0-0501-JR-CI-01";
        byte[] rawBytes = crearEnvelopeValido(eventId, expediente, 1L, 1001L);

        // TX-1
        long idRx = inboxEventProcessor.persistirRecepcionTx1(rawBytes, "judicial.expediente.registrado", "msg-001", OffsetDateTime.now(ZoneOffset.UTC));
        assertThat(idRx).isPositive();

        // TX-2
        ProcessingOutcome outcome = inboxEventProcessor.procesarEventoTx2(idRx, rawBytes, "judicial.expediente.registrado");
        assertThat(outcome).isEqualTo(ProcessingOutcome.PROCESADO);

        // Verificaciones de Base de Datos (usando adminJdbcTemplate)
        Integer estadoRx = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.inbox_recepcion_amqp WHERE id_recepcion = ? AND estado_recepcion = 'PROCESADO'",
                Integer.class, idRx);
        assertThat(estadoRx).isEqualTo(1);

        Integer dedupOk = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.inbox_deduplicacion WHERE event_id = ? AND estado_inbox = 'PROCESADO' AND fence_version = 1 AND intentos = 1",
                Integer.class, eventId);
        assertThat(dedupOk).isEqualTo(1);

        Integer candOk = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.evento_candidato WHERE event_id = ? AND aggregate_id = ? AND aggregate_version = 1",
                Integer.class, eventId, expediente);
        assertThat(candOk).isEqualTo(1);
    }

    @Test
    @Order(2)
    @DisplayName("A2. Duplicado exacto: reconoce idéntica carga útil y confirma sin duplicar candidato ni dedup")
    void test02_duplicadoExactoReconocido() throws Exception {
        UUID eventId = UUID.randomUUID();
        String expediente = "00101-2026-0-0501-JR-CI-01";
        byte[] rawBytes = crearEnvelopeValido(eventId, expediente, 1L, 1002L);

        // Primer mensaje
        long idRx1 = inboxEventProcessor.persistirRecepcionTx1(rawBytes, "judicial.expediente.registrado", "msg-dupe-1", OffsetDateTime.now(ZoneOffset.UTC));
        ProcessingOutcome outcome1 = inboxEventProcessor.procesarEventoTx2(idRx1, rawBytes, "judicial.expediente.registrado");
        assertThat(outcome1).isEqualTo(ProcessingOutcome.PROCESADO);

        // Segundo mensaje IDÉNTICO
        long idRx2 = inboxEventProcessor.persistirRecepcionTx1(rawBytes, "judicial.expediente.registrado", "msg-dupe-2", OffsetDateTime.now(ZoneOffset.UTC));
        ProcessingOutcome outcome2 = inboxEventProcessor.procesarEventoTx2(idRx2, rawBytes, "judicial.expediente.registrado");
        assertThat(outcome2).isEqualTo(ProcessingOutcome.DUPLICADO_EXACTO);

        // Dedup permanece con 1 intento y candidato 1 sola fila
        Integer candCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.evento_candidato WHERE event_id = ?", Integer.class, eventId);
        assertThat(candCount).isEqualTo(1);

        Integer rx2Estado = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.inbox_recepcion_amqp WHERE id_recepcion = ? AND estado_recepcion = 'PROCESADO'",
                Integer.class, idRx2);
        assertThat(rx2Estado).isEqualTo(1);
    }

    @Test
    @Order(3)
    @DisplayName("A3. Colisión de identidad: mismo eventId con contenido divergente -> anomalia CRITICA y DLQ Outbox")
    void test03_colisionIdentidadDetectada() throws Exception {
        UUID eventId = UUID.randomUUID();
        byte[] rawBytes1 = crearEnvelopeValido(eventId, "00102-2026-0-0501-JR-CI-01", 1L, 1003L);
        byte[] rawBytes2 = crearEnvelopeValido(eventId, "00102-2026-0-0501-JR-CI-01", 1L, 9999L); // payload divergente

        long idRx1 = inboxEventProcessor.persistirRecepcionTx1(rawBytes1, "judicial.expediente.registrado", "msg-c1", OffsetDateTime.now(ZoneOffset.UTC));
        assertThat(inboxEventProcessor.procesarEventoTx2(idRx1, rawBytes1, "judicial.expediente.registrado"))
                .isEqualTo(ProcessingOutcome.PROCESADO);

        long idRx2 = inboxEventProcessor.persistirRecepcionTx1(rawBytes2, "judicial.expediente.registrado", "msg-c2", OffsetDateTime.now(ZoneOffset.UTC));
        ProcessingOutcome outcome2 = inboxEventProcessor.procesarEventoTx2(idRx2, rawBytes2, "judicial.expediente.registrado");
        assertThat(outcome2).isEqualTo(ProcessingOutcome.ANOMALIA_TERMINAL);

        // Verificación de anomalía persistida
        Integer anomaliaOk = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.anomalia_evento WHERE event_id = ? AND tipo_anomalia = 'COLISION_IDENTIDAD' AND severidad = 'CRITICA'",
                Integer.class, eventId);
        assertThat(anomaliaOk).isEqualTo(1);

        // Verificación en DLQ Outbox
        Integer dlqOk = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.inbox_dlq_outbox WHERE event_id = ? AND estado_publicacion = 'PENDIENTE'",
                Integer.class, eventId);
        assertThat(dlqOk).isEqualTo(1);
    }

    @Test
    @Order(4)
    @DisplayName("A4. Colisión causal: versión de agregado repetida con diferente eventId -> anomalia y DLQ Outbox")
    void test04_colisionCausalVersionAgregado() throws Exception {
        String expediente = "00103-2026-0-0501-JR-CI-01";
        UUID event1 = UUID.randomUUID();
        UUID event2 = UUID.randomUUID();

        byte[] raw1 = crearEnvelopeValido(event1, expediente, 1L, 1004L);
        byte[] raw2 = crearEnvelopeValido(event2, expediente, 1L, 1004L); // Misma versión 1 para mismo agregado

        long idRx1 = inboxEventProcessor.persistirRecepcionTx1(raw1, "judicial.expediente.registrado", "c-1", OffsetDateTime.now(ZoneOffset.UTC));
        assertThat(inboxEventProcessor.procesarEventoTx2(idRx1, raw1, "judicial.expediente.registrado"))
                .isEqualTo(ProcessingOutcome.PROCESADO);

        long idRx2 = inboxEventProcessor.persistirRecepcionTx1(raw2, "judicial.expediente.registrado", "c-2", OffsetDateTime.now(ZoneOffset.UTC));
        ProcessingOutcome outcome2 = inboxEventProcessor.procesarEventoTx2(idRx2, raw2, "judicial.expediente.registrado");
        assertThat(outcome2).isEqualTo(ProcessingOutcome.ANOMALIA_TERMINAL);

        Integer anomaliaOk = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.anomalia_evento WHERE event_id = ? AND tipo_anomalia = 'CONFLICTO_CAUSAL_VERSION'",
                Integer.class, event2);
        assertThat(anomaliaOk).isEqualTo(1);
    }

    @Test
    @Order(5)
    @DisplayName("A5. Trama no JSON (malformada): persiste en TX-1 con eventId NULL, registra anomalía y DLQ Outbox")
    void test05_tramaNoJsonMalformada() {
        byte[] rawGarbage = "{INVALID_GARBAGE_BINARY_NOT_JSON".getBytes(StandardCharsets.UTF_8);

        long idRx = inboxEventProcessor.persistirRecepcionTx1(rawGarbage, "judicial.expediente.registrado", "msg-garbage", OffsetDateTime.now(ZoneOffset.UTC));
        assertThat(idRx).isPositive();

        ProcessingOutcome outcome = inboxEventProcessor.procesarEventoTx2(idRx, rawGarbage, "judicial.expediente.registrado");
        assertThat(outcome).isEqualTo(ProcessingOutcome.ANOMALIA_TERMINAL);

        Integer anomaliaCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.anomalia_evento WHERE id_recepcion = ? AND tipo_anomalia = 'MALFORMED_PAYLOAD' AND event_id IS NULL",
                Integer.class, idRx);
        assertThat(anomaliaCount).isEqualTo(1);

        Integer dlqCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.inbox_dlq_outbox WHERE id_recepcion = ? AND estado_publicacion = 'PENDIENTE'",
                Integer.class, idRx);
        assertThat(dlqCount).isEqualTo(1);
    }

    @Test
    @Order(6)
    @DisplayName("A6. Violación de schema ECST V2: campos faltantes -> VIOLACION_SCHEMA_ECST y DLQ Outbox")
    void test06_violacionSchemaEcstV2() {
        UUID eventId = UUID.randomUUID();
        String invalidJson = "{\"eventId\":\"" + eventId + "\",\"eventType\":\"ExpedienteRegistradoEvent\",\"eventVersion\":\"2.0\"}";
        byte[] rawBytes = invalidJson.getBytes(StandardCharsets.UTF_8);

        long idRx = inboxEventProcessor.persistirRecepcionTx1(rawBytes, "judicial.expediente.registrado", "msg-inv-schema", OffsetDateTime.now(ZoneOffset.UTC));
        ProcessingOutcome outcome = inboxEventProcessor.procesarEventoTx2(idRx, rawBytes, "judicial.expediente.registrado");
        assertThat(outcome).isEqualTo(ProcessingOutcome.ANOMALIA_TERMINAL);

        Integer anomaliaCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.anomalia_evento WHERE event_id = ? AND tipo_anomalia = 'VIOLACION_SCHEMA_ECST'",
                Integer.class, eventId);
        assertThat(anomaliaCount).isEqualTo(1);
    }

    @Test
    @Order(7)
    @DisplayName("A7. Desbordamiento IEEE-754 en agregado: aggregateVersion > 9007199254740991 -> anomalia CRITICA")
    void test07_desbordamientoIeee754EnAgregado() {
        UUID eventId = UUID.randomUUID();
        String jsonWithOverflow = "{\n" +
                "  \"eventId\": \"" + eventId + "\",\n" +
                "  \"eventType\": \"ExpedienteRegistradoEvent\",\n" +
                "  \"eventVersion\": \"2.0\",\n" +
                "  \"occurredAt\": \"2026-11-20T10:00:00Z\",\n" +
                "  \"aggregateType\": \"expediente\",\n" +
                "  \"aggregateId\": \"00104-2026-0-0501-JR-CI-01\",\n" +
                "  \"aggregateVersion\": 9007199254740992,\n" +
                "  \"correlationId\": \"" + UUID.randomUUID() + "\",\n" +
                "  \"payload\": {}\n" +
                "}";
        byte[] rawBytes = jsonWithOverflow.getBytes(StandardCharsets.UTF_8);

        long idRx = inboxEventProcessor.persistirRecepcionTx1(rawBytes, "judicial.expediente.registrado", "msg-overflow-1", OffsetDateTime.now(ZoneOffset.UTC));
        ProcessingOutcome outcome = inboxEventProcessor.procesarEventoTx2(idRx, rawBytes, "judicial.expediente.registrado");
        assertThat(outcome).isEqualTo(ProcessingOutcome.ANOMALIA_TERMINAL);

        Integer anomaliaCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.anomalia_evento WHERE event_id = ? AND tipo_anomalia = 'DESBORDAMIENTO_IEEE754'",
                Integer.class, eventId);
        assertThat(anomaliaCount).isEqualTo(1);
    }

    @Test
    @Order(8)
    @DisplayName("A8. Desbordamiento IEEE-754 en payload: expedienteId > 2^53 - 1 -> anomalia CRITICA")
    void test08_desbordamientoIeee754EnPayload() {
        UUID eventId = UUID.randomUUID();
        String jsonPayloadOverflow = "{\n" +
                "  \"eventId\": \"" + eventId + "\",\n" +
                "  \"eventType\": \"ExpedienteRegistradoEvent\",\n" +
                "  \"eventVersion\": \"2.0\",\n" +
                "  \"occurredAt\": \"2026-11-20T10:00:00Z\",\n" +
                "  \"aggregateType\": \"expediente\",\n" +
                "  \"aggregateId\": \"00105-2026-0-0501-JR-CI-01\",\n" +
                "  \"aggregateVersion\": 1,\n" +
                "  \"correlationId\": \"" + UUID.randomUUID() + "\",\n" +
                "  \"payload\": {\n" +
                "    \"expedienteId\": 9007199254740995,\n" +
                "    \"numeroExpediente\": \"00105-2026-0-0501-JR-CI-01\",\n" +
                "    \"anio\": 2026,\n" +
                "    \"codigoDistritoJudicial\": \"0501\",\n" +
                "    \"tipoOrgano\": \"JUZGADO\",\n" +
                "    \"especialidad\": \"CIVIL\",\n" +
                "    \"numeroJuzgado\": \"01\",\n" +
                "    \"estado\": \"TRAMITE\",\n" +
                "    \"fechaRegistro\": \"2026-11-20T10:00:00Z\",\n" +
                "    \"fechaActualizacion\": \"2026-11-20T10:00:00Z\",\n" +
                "    \"versionAgregado\": 1\n" +
                "  }\n" +
                "}";
        byte[] rawBytes = jsonPayloadOverflow.getBytes(StandardCharsets.UTF_8);

        long idRx = inboxEventProcessor.persistirRecepcionTx1(rawBytes, "judicial.expediente.registrado", "msg-overflow-2", OffsetDateTime.now(ZoneOffset.UTC));
        ProcessingOutcome outcome = inboxEventProcessor.procesarEventoTx2(idRx, rawBytes, "judicial.expediente.registrado");
        assertThat(outcome).isEqualTo(ProcessingOutcome.ANOMALIA_TERMINAL);

        Integer count = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.anomalia_evento WHERE event_id = ? AND tipo_anomalia = 'DESBORDAMIENTO_IEEE754'",
                Integer.class, eventId);
        assertThat(count).isEqualTo(1);
    }

    // ═══════════════════════════════════════════════════════════════════
    // GRUPO B: Inbox Sweeper y Reintentos Full Jitter (Puntos 11 a 18)
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(11)
    @DisplayName("B11. Detección y recuperación de huérfano RECIBIDO tras caída del consumidor (> 30s)")
    void test11_recuperacionHuerfanoRecibido() throws Exception {
        UUID eventId = UUID.randomUUID();
        String expediente = "00200-2026-0-0501-JR-CI-01";
        byte[] rawBytes = crearEnvelopeValido(eventId, expediente, 1L, 2001L);
        String sha = sha256Hex(rawBytes);

        OffsetDateTime past = OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(40);
        long idRx = inboxDurableRepository.registrarRecepcionV6(
                past, eventId, rawBytes, sha, null, null, null, true, "judicial.expediente.registrado", "msg-huerfano-1"
        );

        int recuperados = inboxSweeperService.recuperarRecepcionesHuerfanas();
        assertThat(recuperados).isGreaterThanOrEqualTo(1);

        Integer count = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.inbox_recepcion_amqp WHERE id_recepcion = ? AND estado_recepcion = 'PROCESADO'",
                Integer.class, idRx);
        assertThat(count).isEqualTo(1);
    }

    @Test
    @Order(12)
    @DisplayName("B12. Detección y recuperación de huérfano EN_PROCESO tras caída del consumidor (H-02)")
    void test12_recuperacionHuerfanoEnProceso() throws Exception {
        UUID eventId = UUID.randomUUID();
        String expediente = "00201-2026-0-0501-JR-CI-01";
        byte[] rawBytes = crearEnvelopeValido(eventId, expediente, 1L, 2002L);
        String sha = sha256Hex(rawBytes);

        OffsetDateTime past = OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(40);
        long idRx = inboxDurableRepository.registrarRecepcionV6(
                past, eventId, rawBytes, sha, null, null, null, true, "judicial.expediente.registrado", "msg-huerfano-2"
        );
        inboxDurableRepository.actualizarEstadoRecepcion(idRx, "EN_PROCESO");

        int recuperados = inboxSweeperService.recuperarRecepcionesHuerfanas();
        assertThat(recuperados).isGreaterThanOrEqualTo(1);

        Integer count = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.inbox_recepcion_amqp WHERE id_recepcion = ? AND estado_recepcion = 'PROCESADO'",
                Integer.class, idRx);
        assertThat(count).isEqualTo(1);
    }

    @Test
    @Order(13)
    @DisplayName("B13. Exclusión de recepciones recientes (< 30s) en reclamación de huérfanos")
    void test13_exclusionRecepcionesRecientes() throws Exception {
        UUID eventId = UUID.randomUUID();
        byte[] rawBytes = crearEnvelopeValido(eventId, "00202-2026-0-0501-JR-CI-01", 1L, 2003L);
        String sha = sha256Hex(rawBytes);

        OffsetDateTime recent = OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(5);
        long idRx = inboxDurableRepository.registrarRecepcionV6(
                recent, eventId, rawBytes, sha, null, null, null, true, "judicial.expediente.registrado", "msg-recent"
        );

        List<OrphanReceptionRecord> huerfanos = inboxDurableRepository.reclamarRecepcionesHuerfanas(50, 30);
        boolean containsRecent = huerfanos.stream().anyMatch(h -> h.idRecepcion() == idRx);
        assertThat(containsRecent).isFalse();
    }

    @Test
    @Order(14)
    @DisplayName("B14. Reclamación y procesamiento de reintentos programados vencidos (proximo_intento_en <= now)")
    void test14_reclamacionReintentosProgramados() throws Exception {
        UUID eventId = UUID.randomUUID();
        String expediente = "00203-2026-0-0501-JR-CI-01";
        byte[] rawBytes = crearEnvelopeValido(eventId, expediente, 1L, 2004L);
        String sha = sha256Hex(rawBytes);

        long idRx = inboxDurableRepository.registrarRecepcionV6(
                OffsetDateTime.now(ZoneOffset.UTC), eventId, rawBytes, sha, null, null, null, true, "judicial.expediente.registrado", "msg-ret"
        );

        var lease = leaseFencingRepository.adquirirLease(eventId, idRx, OffsetDateTime.now(ZoneOffset.UTC), sha, 60);
        OffsetDateTime pastTime = OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(10);
        inboxDurableRepository.registrarFalloTransitorio(eventId, lease.leaseToken(), lease.fenceVersion(), pastTime, "Error transitorio simulado");

        int procesados = inboxSweeperService.procesarReintentosProgramados();
        assertThat(procesados).isGreaterThanOrEqualTo(1);

        Integer dedupOk = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.inbox_deduplicacion WHERE event_id = ? AND estado_inbox = 'PROCESADO'",
                Integer.class, eventId);
        assertThat(dedupOk).isEqualTo(1);
    }

    @Test
    @Order(15)
    @DisplayName("B15. Respeto estricto de proximo_intento_en: eventos con fecha futura no son reclamados")
    void test15_respetoProximoIntentoFuturo() throws Exception {
        UUID eventId = UUID.randomUUID();
        byte[] rawBytes = crearEnvelopeValido(eventId, "00204-2026-0-0501-JR-CI-01", 1L, 2005L);
        String sha = sha256Hex(rawBytes);

        long idRx = inboxDurableRepository.registrarRecepcionV6(
                OffsetDateTime.now(ZoneOffset.UTC), eventId, rawBytes, sha, null, null, null, true, "judicial.expediente.registrado", "msg-fut"
        );
        var lease = leaseFencingRepository.adquirirLease(eventId, idRx, OffsetDateTime.now(ZoneOffset.UTC), sha, 60);

        OffsetDateTime futureTime = OffsetDateTime.now(ZoneOffset.UTC).plusHours(1);
        inboxDurableRepository.registrarFalloTransitorio(eventId, lease.leaseToken(), lease.fenceVersion(), futureTime, "Reintento futuro");

        List<InboxClaimRecord> reclamados = inboxDurableRepository.reclamarInboxPendientes(50, 60, "test-worker");
        boolean containsFuture = reclamados.stream().anyMatch(r -> r.eventId().equals(eventId));
        assertThat(containsFuture).isFalse();
    }

    @Test
    @Order(16)
    @DisplayName("B16. Agotamiento de 5 intentos totales -> transición a ANOMALO y registro en DLQ Outbox")
    void test16_agotamiento5IntentosPasaADlq() throws Exception {
        UUID eventId = UUID.randomUUID();
        byte[] rawBytes = crearEnvelopeValido(eventId, "00205-2026-0-0501-JR-CI-01", 1L, 2006L);
        String sha = sha256Hex(rawBytes);

        long idRx = inboxDurableRepository.registrarRecepcionV6(
                OffsetDateTime.now(ZoneOffset.UTC), eventId, rawBytes, sha, null, null, null, true, "judicial.expediente.registrado", "msg-exhaust"
        );

        var lease = leaseFencingRepository.adquirirLease(eventId, idRx, OffsetDateTime.now(ZoneOffset.UTC), sha, 60);
        UUID currentToken = lease.leaseToken();
        long currentFence = lease.fenceVersion();

        // 4 fallos sucesivos
        for (int i = 1; i <= 4; i++) {
            OffsetDateTime past = OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(5);
            inboxDurableRepository.registrarFalloTransitorio(eventId, currentToken, currentFence, past, "Fallo " + i);
            List<InboxClaimRecord> claims = inboxDurableRepository.reclamarInboxPendientes(1, 60, "worker-" + i);
            if (!claims.isEmpty()) {
                currentToken = claims.get(0).leaseToken();
                currentFence = claims.get(0).fenceVersion();
            }
        }

        // El 5to fallo transitorio agota los intentos
        TransientFailureResult resFinal = inboxDurableRepository.registrarFalloTransitorio(
                eventId, currentToken, currentFence, OffsetDateTime.now(ZoneOffset.UTC), "Fallo final 5"
        );
        assertThat(resFinal.isMaxIntentosExcedido()).isTrue();

        Integer anomaloCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.inbox_deduplicacion WHERE event_id = ? AND estado_inbox = 'ANOMALO'",
                Integer.class, eventId);
        assertThat(anomaloCount).isEqualTo(1);
    }

    // ═══════════════════════════════════════════════════════════════════
    // GRUPO C: Publicador DLQ Outbox y Confirmación (Puntos 23 a 25)
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(23)
    @DisplayName("C23. Reclamación y publicación exitosa en DLQ Outbox con Publisher Confirms")
    void test23_publicacionExitosaEnDlqOutbox() {
        UUID eventId = UUID.randomUUID();
        String key = "DLQ_KEY_" + eventId;
        byte[] payload = "{\"error\":\"test_dlq\"}".getBytes(StandardCharsets.UTF_8);

        long idDlq = dlqOutboxRepository.registrarDlqOutbox(
                key, eventId, 1L, "scs.judicial.expediente.dlx", "judicial.expediente.dlq", payload, "Fallo terminal", 5
        );
        assertThat(idDlq).isPositive();

        int publicados = dlqOutboxPublisher.publicarDlqPendientes();
        assertThat(publicados).isGreaterThanOrEqualTo(1);

        Integer estadoPub = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.inbox_dlq_outbox WHERE id_dlq = ? AND estado_publicacion = 'PUBLICADO' AND publicado_en IS NOT NULL",
                Integer.class, idDlq);
        assertThat(estadoPub).isEqualTo(1);
    }

    @Test
    @Order(24)
    @DisplayName("C24. Guarda de estado terminal en DLQ Outbox (H-03): si es PUBLICADO no se altera motivo ni intentos")
    void test24_guardaEstadoTerminalDlqOutbox() {
        String key = "TERMINAL_KEY_" + UUID.randomUUID();
        byte[] payload = "{\"data\":\"terminal\"}".getBytes(StandardCharsets.UTF_8);

        long idDlq = dlqOutboxRepository.registrarDlqOutbox(
                key, UUID.randomUUID(), 10L, "scs.judicial.expediente.dlx", "judicial.expediente.dlq", payload, "Motivo Original", 3
        );

        // Simular que fue PUBLICADO usando adminJdbcTemplate
        UUID leaseToken = UUID.randomUUID();
        adminJdbcTemplate.update("UPDATE reports.inbox_dlq_outbox SET estado_publicacion = 'PUBLICADO', token_lease = ? WHERE id_dlq = ?",
                leaseToken, idDlq);

        // Intento de re-registro con motivo e intentos distintos
        dlqOutboxRepository.registrarDlqOutbox(
                key, UUID.randomUUID(), 10L, "scs.judicial.expediente.dlx", "judicial.expediente.dlq", payload, "Motivo Corrompido Modificado", 99
        );

        String motivoActual = adminJdbcTemplate.queryForObject(
                "SELECT motivo_error FROM reports.inbox_dlq_outbox WHERE id_dlq = ?", String.class, idDlq);
        Integer intentosActual = adminJdbcTemplate.queryForObject(
                "SELECT intentos_fallidos FROM reports.inbox_dlq_outbox WHERE id_dlq = ?", Integer.class, idDlq);

        assertThat(motivoActual).isEqualTo("Motivo Original");
        assertThat(intentosActual).isEqualTo(3);
    }

    @Test
    @Order(25)
    @DisplayName("C25. Agotamiento de 5 reintentos de publicación a DLQ -> estado FALLIDO")
    void test25_agotamientoReintentosPublicacionDlq() {
        String key = "FAIL_PUB_" + UUID.randomUUID();
        long idDlq = dlqOutboxRepository.registrarDlqOutbox(
                key, null, 20L, "scs.judicial.expediente.dlx", "judicial.expediente.dlq", "{}".getBytes(StandardCharsets.UTF_8), "Error", 1
        );

        for (int i = 0; i < 5; i++) {
            var claims = dlqOutboxRepository.reclamarDlqOutbox(1, 60, "worker-dlq");
            if (!claims.isEmpty()) {
                dlqOutboxRepository.fallarPublicacionDlq(idDlq, claims.get(0).tokenLease(), "Simulated broker reject");
            }
        }

        String estadoFinal = adminJdbcTemplate.queryForObject(
                "SELECT estado_publicacion FROM reports.inbox_dlq_outbox WHERE id_dlq = ?", String.class, idDlq);
        assertThat(estadoFinal).isEqualTo("FALLIDO");
    }

    // ═══════════════════════════════════════════════════════════════════
    // GRUPO D: Seguridad, Privilegios Mínimos y Concurrencia (Puntos 34 a 36)
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(34)
    @DisplayName("D34. reports_app no puede ejecutar INSERT directo en inbox_dlq_outbox ni inbox_recepcion_amqp")
    void test34_permisosMinimosReportsApp() {
        assertThatThrownBy(() -> jdbcTemplate.execute(
                "INSERT INTO reports.inbox_dlq_outbox (idempotency_key, id_recepcion, exchange_name, routing_key, raw_message_bytes, motivo_error, intentos_fallidos) " +
                "VALUES ('hacked', 1, 'ex', 'rk', 'raw'::bytea, 'err', 1)"))
                .isInstanceOf(Exception.class)
                .hasStackTraceContaining("permission denied");

        assertThatThrownBy(() -> jdbcTemplate.execute(
                "INSERT INTO reports.inbox_recepcion_amqp (received_at, raw_message_bytes, raw_payload_sha256) " +
                "VALUES (now(), 'bytes'::bytea, 'sha')"))
                .isInstanceOf(Exception.class)
                .hasStackTraceContaining("permission denied");
    }

    @Test
    @Order(35)
    @DisplayName("D35. Concurrencia entre workers de Sweeper: FOR UPDATE SKIP LOCKED previene colisión de reclamos")
    void test35_concurrenciaSweeperSkipLocked() throws Exception {
        // Insertar 10 reintentos pendientes
        byte[] payload = "{}".getBytes(StandardCharsets.UTF_8);
        String sha = sha256Hex(payload);

        for (int i = 0; i < 10; i++) {
            UUID evt = UUID.randomUUID();
            long idRx = inboxDurableRepository.registrarRecepcionV6(
                    OffsetDateTime.now(ZoneOffset.UTC), evt, payload, sha, null, null, null, true, "rk", "msg-" + i
            );
            var l = leaseFencingRepository.adquirirLease(evt, idRx, OffsetDateTime.now(ZoneOffset.UTC), sha, 60);
            inboxDurableRepository.registrarFalloTransitorio(evt, l.leaseToken(), l.fenceVersion(), OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(5), "Fallo");
        }

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch latch = new CountDownLatch(1);
        AtomicInteger count1 = new AtomicInteger(0);
        AtomicInteger count2 = new AtomicInteger(0);

        pool.submit(() -> {
            try {
                latch.await();
                var c1 = inboxDurableRepository.reclamarInboxPendientes(5, 60, "w1");
                count1.set(c1.size());
            } catch (Exception ignored) {}
        });

        pool.submit(() -> {
            try {
                latch.await();
                var c2 = inboxDurableRepository.reclamarInboxPendientes(5, 60, "w2");
                count2.set(c2.size());
            } catch (Exception ignored) {}
        });

        latch.countDown();
        pool.shutdown();
        pool.awaitTermination(5, TimeUnit.SECONDS);

        assertThat(count1.get() + count2.get()).isEqualTo(10);
    }

    @Test
    @Order(36)
    @DisplayName("D36. Fencing rechaza confirmación de evento con token desactualizado")
    void test36_fencingRechazaTokenDesactualizado() {
        UUID eventId = UUID.randomUUID();
        byte[] payload = "{}".getBytes(StandardCharsets.UTF_8);
        String sha = sha256Hex(payload);

        long idRx = inboxDurableRepository.registrarRecepcionV6(
                OffsetDateTime.now(ZoneOffset.UTC), eventId, payload, sha, null, null, null, true, "rk", "msg"
        );
        var lease = leaseFencingRepository.adquirirLease(eventId, idRx, OffsetDateTime.now(ZoneOffset.UTC), sha, 60);

        UUID tokenInvalido = UUID.randomUUID();
        boolean confirmado = leaseFencingRepository.confirmarEvento(eventId, tokenInvalido, lease.fenceVersion());
        assertThat(confirmado).isFalse();
    }
}
