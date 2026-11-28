package pe.gob.pj.ayacucho.judicial.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ActualizarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.expediente.dto.RegistrarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.expediente.service.ExpedienteService;
import pe.gob.pj.ayacucho.judicial.shared.domain.EstadoPublicacion;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventEnvelope;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventRouting;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxPublisherService;

import java.time.Instant;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TASK-JUD-06-C-02 / TASK-INT-06: Suite de validación de integración real con PostgreSQL 16 y RabbitMQ
 * para eventos del agregado Expediente (EXPEDIENTE_REGISTRADO, EXPEDIENTE_ACTUALIZADO) mediante Testcontainers.
 *
 * <p>Verificaciones cubiertas:
 * <ol>
 *   <li>Declaración física y topología completa en broker RabbitMQ (Exchanges, Queues, DLX, DLQ, Bindings).</li>
 *   <li>Publicación real de EXPEDIENTE_REGISTRADO con Publisher Confirm ACK correlacionado.</li>
 *   <li>Publicación real de EXPEDIENTE_ACTUALIZADO con aggregate_version monotónico = 2 y ACK.</li>
 *   <li>Validación del sobre canónico ECST V2 y minimización de datos (Ley N° 29733).</li>
 *   <li>Persistencia física de mensajes (deliveryMode = PERSISTENT) y garantías de entrega.</li>
 *   <li>Control efectivo del scheduler del Outbox (app.outbox.publisher.enabled=false / true).</li>
 *   <li>Preservación de rutas y aislamiento respecto a depósitos y solicitudes preexistentes.</li>
 *   <li>Aislamiento de contingencia mediante DLX y DLQ sin ciclos.</li>
 * </ol>
 */
@Testcontainers
@SpringBootTest
@ActiveProfiles("postgres")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class ExpedienteOutboxRabbitMqRealIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("test_judicial_db")
            .withUsername("judicial_admin")
            .withPassword("judicial_admin_pass");

    @Container
    private static final RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:3-management-alpine");

    @DynamicPropertySource
    static void configureDynamicProperties(DynamicPropertyRegistry registry) {
        prepareRuntimeRole();
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
        registry.add("spring.rabbitmq.host", rabbitmq::getHost);
        registry.add("spring.rabbitmq.port", rabbitmq::getAmqpPort);
        registry.add("spring.rabbitmq.username", rabbitmq::getAdminUsername);
        registry.add("spring.rabbitmq.password", rabbitmq::getAdminPassword);
    }

    private static void prepareRuntimeRole() {
        if (!postgres.isRunning()) postgres.start();
        try (Connection connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE ROLE judicial_app NOLOGIN");
        } catch (SQLException failure) {
            throw new IllegalStateException("No se pudo preparar judicial_app para Flyway V13", failure);
        }
    }

    @Autowired
    private ExpedienteService expedienteService;

    @Autowired
    private ExpedienteRepository expedienteRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private OutboxPublisherService publisherService;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private RabbitAdmin rabbitAdmin;

    private static final AtomicInteger SECUENCIAL_EXP = new AtomicInteger(
            (int) (System.currentTimeMillis() % 80000) + 10000
    );

    private static String generarNumeroExpedienteUnico() {
        int sec = SECUENCIAL_EXP.incrementAndGet();
        return String.format("%05d-2024-0-AYAC-JR-CI-01", sec);
    }

    @BeforeEach
    void setUp() {
        this.rabbitAdmin = new RabbitAdmin(rabbitTemplate);
    }

    @AfterEach
    void tearDown() {
        // Asegurar que el publisher quede deshabilitado en el contexto de pruebas según application-postgres.yml
        publisherService.setEnabled(false);
    }

    // ── 1. Declaración Física de Topología en RabbitMQ ─────────────────────────
    @Test
    @Order(1)
    @DisplayName("01. Declaración física de topología: Exchange topic, colas durables, DLX, DLQ y bindings")
    void test01_declaracionFisicaTopologiaRabbitMq() {
        // 1.1 Verificar cola principal de expedientes en el broker
        QueueInformation queueInfo = rabbitAdmin.getQueueInfo(JudicialEventRouting.QUEUE_EXPEDIENTES);
        assertNotNull(queueInfo, "La cola principal scs.judicial.expediente-eventos.queue debe existir físicamente en RabbitMQ");
        assertEquals(JudicialEventRouting.QUEUE_EXPEDIENTES, queueInfo.getName());

        // 1.2 Verificar DLQ de expedientes en el broker
        QueueInformation dlqInfo = rabbitAdmin.getQueueInfo(JudicialEventRouting.DLQ_EXPEDIENTES);
        assertNotNull(dlqInfo, "La DLQ scs.judicial.expediente-eventos.dlq debe existir físicamente en RabbitMQ");
        assertEquals(JudicialEventRouting.DLQ_EXPEDIENTES, dlqInfo.getName());

        // 1.3 Verificar propiedades de la cola principal
        Properties props = rabbitAdmin.getQueueProperties(JudicialEventRouting.QUEUE_EXPEDIENTES);
        assertNotNull(props, "Las propiedades de la cola de expedientes deben ser recuperables");

        // 1.4 Probar enrutamiento directo de contingencia hacia DLX
        String payloadDlq = "{\"test\":\"dlq-contingencia-expediente\"}";
        rabbitTemplate.convertAndSend(
                JudicialEventRouting.DLX_EXPEDIENTES,
                JudicialEventRouting.ROUTING_KEY_EXPEDIENTES_DLQ,
                payloadDlq
        );

        Message receivedDlq = rabbitTemplate.receive(JudicialEventRouting.DLQ_EXPEDIENTES, 3000);
        assertNotNull(receivedDlq, "El mensaje enviado al DLX debe enrutarse físicamente hacia la DLQ de expedientes");
        assertEquals(JudicialEventRouting.DLX_EXPEDIENTES, receivedDlq.getMessageProperties().getReceivedExchange());
        assertEquals(JudicialEventRouting.ROUTING_KEY_EXPEDIENTES_DLQ, receivedDlq.getMessageProperties().getReceivedRoutingKey());
    }

    // ── 2. Publicación Real de EXPEDIENTE_REGISTRADO con ACK ──────────────────
    @Test
    @Order(2)
    @DisplayName("02. Publicación real de EXPEDIENTE_REGISTRADO: Outbox PENDIENTE -> ACK -> PUBLICADO y llegada a cola")
    void test02_publicacionRealExpedienteRegistradoConAck() throws Exception {
        // Crear cola temporal exclusiva para inspección de payload sin drenar la cola compartida
        String tempQueueName = "scs.judicial.test-expediente-verify." + UUID.randomUUID();
        Queue tempQueue = new Queue(tempQueueName, false, true, true);
        rabbitAdmin.declareQueue(tempQueue);
        Binding tempBinding = BindingBuilder.bind(tempQueue)
                .to(new TopicExchange(JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS))
                .with(JudicialEventRouting.ROUTING_KEY_EXPEDIENTES_PATTERN);
        rabbitAdmin.declareBinding(tempBinding);

        try {
            // Medir profundidad inicial de la cola principal de expedientes
            QueueInformation qInfoBefore = rabbitAdmin.getQueueInfo(JudicialEventRouting.QUEUE_EXPEDIENTES);
            int countBefore = qInfoBefore != null ? qInfoBefore.getMessageCount() : 0;

            // 1. Registrar expediente de prueba
            String numExp = generarNumeroExpedienteUnico();
            UUID usuarioId = UUID.randomUUID();
            RegistrarExpedienteRequest req = new RegistrarExpedienteRequest(
                    numExp,
                    2024,
                    "AYAC",
                    "JR",
                    "CI",
                    "01",
                    "CIVIL - CONTRATOS",
                    "Dr. TEST JUEZ",
                    "Sra. TEST SECRETARIO"
            );

            ExpedienteResponse resp = expedienteService.registrar(req, usuarioId, "127.0.0.1");
            assertNotNull(resp);
            assertNotNull(resp.idExpediente());
            assertEquals(1L, resp.versionAgregado());

            // 2. Verificar estado en Outbox DB (PostgreSQL 16)
            List<Map<String, Object>> outboxRows = jdbcTemplate.queryForList(
                    "SELECT id_evento, tipo_evento, agregado_tipo, agregado_id, aggregate_version, event_version, estado_publicacion, correlation_id " +
                    "FROM outbox_event WHERE agregado_tipo = 'expediente' AND agregado_id = ?",
                    String.valueOf(resp.idExpediente())
            );
            assertEquals(1, outboxRows.size(), "Debe existir exactamente 1 evento en outbox_event para el expediente registrado");

            Map<String, Object> outboxRow = outboxRows.get(0);
            UUID idEvento = (UUID) outboxRow.get("id_evento");
            assertEquals("EXPEDIENTE_REGISTRADO", outboxRow.get("tipo_evento"));
            assertEquals("2.0", outboxRow.get("event_version"));
            assertEquals(1L, ((Number) outboxRow.get("aggregate_version")).longValue());
            assertEquals("PENDIENTE", outboxRow.get("estado_publicacion"));

            // 3. Ejecutar ciclo de publicación
            int publicados = publisherService.publicarEventosPendientes();
            assertTrue(publicados >= 1, "Al menos 1 evento debió ser publicado exitosamente");

            // 4. Verificar asentamiento en PostgreSQL (Estado PUBLICADO tras ACK)
            OutboxEvent outboxPublicado = outboxEventRepository.findById(idEvento).orElseThrow();
            assertEquals(EstadoPublicacion.PUBLICADO, outboxPublicado.getEstadoPublicacion());
            assertNotNull(outboxPublicado.getPublicadoEn(), "publicado_en debe quedar asentado tras el ACK");
            assertNull(outboxPublicado.getTokenLease(), "token_lease debe limpiarse tras el asentamiento");
            assertNull(outboxPublicado.getReservadoPor(), "reservado_por debe quedar null");

            // 5. Verificar incremento de conteo en la cola principal física
            QueueInformation qInfoAfter = rabbitAdmin.getQueueInfo(JudicialEventRouting.QUEUE_EXPEDIENTES);
            assertNotNull(qInfoAfter);
            assertTrue(qInfoAfter.getMessageCount() >= countBefore + 1,
                    "El conteo en scs.judicial.expediente-eventos.queue debió incrementarse físicamente");

            // 6. Inspeccionar mensaje y contrato ECST V2 desde la cola temporal de pruebas
            Message msg = rabbitTemplate.receive(tempQueueName, 5000);
            assertNotNull(msg, "El mensaje debió recibirse en la cola temporal bound a judicial.expediente.#");

            // 6.1 Persistencia física (deliveryMode = PERSISTENT)
            assertEquals(MessageDeliveryMode.PERSISTENT, msg.getMessageProperties().getReceivedDeliveryMode());
            assertEquals(JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS, msg.getMessageProperties().getReceivedExchange());
            assertEquals(JudicialEventRouting.ROUTING_KEY_EXPEDIENTE_REGISTRADO, msg.getMessageProperties().getReceivedRoutingKey());

            // 6.2 Envoltorio canónico ECST V2
            JudicialEventEnvelope envelope = objectMapper.readValue(msg.getBody(), JudicialEventEnvelope.class);
            assertEquals(idEvento, envelope.getEventId());
            assertEquals("EXPEDIENTE_REGISTRADO", envelope.getEventType());
            assertEquals("2.0", envelope.getEventVersion());
            assertEquals("expediente", envelope.getAggregateType());
            assertEquals(String.valueOf(resp.idExpediente()), envelope.getAggregateId());
            assertEquals(1L, envelope.getAggregateVersion());
            assertEquals((UUID) outboxRow.get("correlation_id"), envelope.getCorrelationId());
            assertNotNull(envelope.getOccurredAt());

            // 6.3 Payload y minimización de datos (Ley N° 29733)
            JsonNode payload = envelope.getPayload();
            assertEquals(resp.idExpediente(), payload.get("expedienteId").asLong());
            assertEquals(numExp, payload.get("numeroExpediente").asText());
            assertEquals(2024, payload.get("anio").asInt());
            assertEquals("AYAC", payload.get("codigoDistritoJudicial").asText());
            assertEquals("JR", payload.get("tipoOrgano").asText());
            assertEquals("CI", payload.get("especialidad").asText());
            assertEquals("01", payload.get("numeroJuzgado").asText());
            assertEquals("EN_TRAMITE", payload.get("estado").asText());
            assertEquals("CIVIL - CONTRATOS", payload.get("materia").asText());
            assertEquals(1L, payload.get("versionAgregado").asLong());

            // Datos protegidos omitidos por minimización de datos
            assertFalse(payload.has("juez"), "El payload ECST no debe exponer nombres de magistrados");
            assertFalse(payload.has("secretario"), "El payload ECST no debe exponer nombres de secretarios");
            assertFalse(payload.has("dni"), "El payload ECST no debe exponer DNI");
            assertFalse(payload.has("partes"), "El payload ECST no debe exponer datos no minimizados de partes");

        } finally {
            rabbitAdmin.deleteQueue(tempQueueName);
        }
    }

    // ── 3. Publicación Real de EXPEDIENTE_ACTUALIZADO con ACK ─────────────────
    @Test
    @Order(3)
    @DisplayName("03. Publicación real de EXPEDIENTE_ACTUALIZADO: aggregate_version monotónico = 2 y ACK")
    void test03_publicacionRealExpedienteActualizadoConAck() throws Exception {
        String tempQueueName = "scs.judicial.test-expediente-update." + UUID.randomUUID();
        Queue tempQueue = new Queue(tempQueueName, false, true, true);
        rabbitAdmin.declareQueue(tempQueue);
        Binding tempBinding = BindingBuilder.bind(tempQueue)
                .to(new TopicExchange(JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS))
                .with(JudicialEventRouting.ROUTING_KEY_EXPEDIENTES_PATTERN);
        rabbitAdmin.declareBinding(tempBinding);

        try {
            // 1. Crear y publicar expediente base (v1)
            String numExp = generarNumeroExpedienteUnico();
            UUID usuarioId = UUID.randomUUID();
            RegistrarExpedienteRequest regReq = new RegistrarExpedienteRequest(
                    numExp, 2024, "AYAC", "JR", "CI", "01",
                    "CIVIL - CONTRATOS", "Dr. TEST", "Sra. TEST"
            );
            ExpedienteResponse baseResp = expedienteService.registrar(regReq, usuarioId, "127.0.0.1");
            publisherService.publicarEventosPendientes();

            // Purgar la cola temporal del mensaje v1 para esperar exclusivamente v2
            rabbitAdmin.purgeQueue(tempQueueName);

            // Medir profundidad antes de v2
            QueueInformation qInfoBefore = rabbitAdmin.getQueueInfo(JudicialEventRouting.QUEUE_EXPEDIENTES);
            int countBefore = qInfoBefore != null ? qInfoBefore.getMessageCount() : 0;

            // 2. Ejecutar actualización sustantiva (materia y estado)
            ActualizarExpedienteRequest actReq = new ActualizarExpedienteRequest("EN_EJECUCION", "FAMILIA - ALIMENTOS", "Dr. TEST", "Sra. TEST");
            ExpedienteResponse actResp = expedienteService.actualizar(baseResp.idExpediente(), actReq, usuarioId, "127.0.0.1");

            assertEquals(2L, actResp.versionAgregado(), "La versión del agregado debe incrementarse a 2");
            assertEquals("EN_EJECUCION", actResp.estado());
            assertEquals("FAMILIA - ALIMENTOS", actResp.materia());

            // 3. Verificar evento Outbox V2 en base de datos
            List<Map<String, Object>> outboxRows = jdbcTemplate.queryForList(
                    "SELECT id_evento, tipo_evento, aggregate_version, event_version, estado_publicacion " +
                    "FROM outbox_event WHERE agregado_tipo = 'expediente' AND agregado_id = ? ORDER BY aggregate_version ASC",
                    String.valueOf(baseResp.idExpediente())
            );
            assertEquals(2, outboxRows.size(), "Debe haber 2 eventos en total para este expediente");

            Map<String, Object> updateRow = outboxRows.stream()
                    .filter(r -> "EXPEDIENTE_ACTUALIZADO".equals(r.get("tipo_evento")))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("Debe existir el evento EXPEDIENTE_ACTUALIZADO"));

            UUID idEventoActualizado = (UUID) updateRow.get("id_evento");
            assertEquals("2.0", updateRow.get("event_version"));
            assertEquals(2L, ((Number) updateRow.get("aggregate_version")).longValue());
            assertEquals("PENDIENTE", updateRow.get("estado_publicacion"));

            // 4. Publicar evento actualizado
            int publicados = publisherService.publicarEventosPendientes();
            assertTrue(publicados >= 1, "El evento EXPEDIENTE_ACTUALIZADO debe ser publicado");

            // 5. Verificar estado PUBLICADO en DB tras confirmación ACK
            OutboxEvent persistido = outboxEventRepository.findById(idEventoActualizado).orElseThrow();
            assertEquals(EstadoPublicacion.PUBLICADO, persistido.getEstadoPublicacion());
            assertNotNull(persistido.getPublicadoEn());

            // 6. Verificar incremento de conteo en cola física
            QueueInformation qInfoAfter = rabbitAdmin.getQueueInfo(JudicialEventRouting.QUEUE_EXPEDIENTES);
            assertNotNull(qInfoAfter);
            assertTrue(qInfoAfter.getMessageCount() >= countBefore + 1);

            // 7. Inspeccionar sobre canónico y payload de actualización
            Message msg = rabbitTemplate.receive(tempQueueName, 5000);
            assertNotNull(msg, "Debe recibirse el mensaje de actualización en la cola temporal");

            assertEquals(JudicialEventRouting.ROUTING_KEY_EXPEDIENTE_ACTUALIZADO, msg.getMessageProperties().getReceivedRoutingKey());
            assertEquals(MessageDeliveryMode.PERSISTENT, msg.getMessageProperties().getReceivedDeliveryMode());

            JudicialEventEnvelope envelope = objectMapper.readValue(msg.getBody(), JudicialEventEnvelope.class);
            assertEquals("EXPEDIENTE_ACTUALIZADO", envelope.getEventType());
            assertEquals("2.0", envelope.getEventVersion());
            assertEquals(2L, envelope.getAggregateVersion());
            assertEquals(String.valueOf(baseResp.idExpediente()), envelope.getAggregateId());

            JsonNode payload = envelope.getPayload();
            assertEquals(2L, payload.get("versionAgregado").asLong());
            assertEquals("FAMILIA - ALIMENTOS", payload.get("materia").asText());
            assertEquals("EN_EJECUCION", payload.get("estado").asText());

            // Datos protegidos omitidos
            assertFalse(payload.has("juez"));
            assertFalse(payload.has("secretario"));

        } finally {
            rabbitAdmin.deleteQueue(tempQueueName);
        }
    }

    // ── 4. Persistencia Física y Publisher Confirms Correlacionados ──────────
    @Test
    @Order(4)
    @DisplayName("04. Persistencia y confirmación: Publisher Confirms correlacionados y deliveryMode PERSISTENT")
    void test04_persistenciaYConfirmacionDelPublisher() throws Exception {
        String tempQueueName = "scs.judicial.test-confirm." + UUID.randomUUID();
        Queue tempQueue = new Queue(tempQueueName, false, true, true);
        rabbitAdmin.declareQueue(tempQueue);
        rabbitAdmin.declareBinding(BindingBuilder.bind(tempQueue)
                .to(new TopicExchange(JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS))
                .with(JudicialEventRouting.ROUTING_KEY_EXPEDIENTE_REGISTRADO));

        try {
            UUID eventId = UUID.randomUUID();
            UUID correlationId = UUID.randomUUID();
            CorrelationData correlationData = new CorrelationData(eventId.toString());

            JudicialEventEnvelope envelope = new JudicialEventEnvelope(
                    eventId,
                    "EXPEDIENTE_REGISTRADO",
                    "2.0",
                    Instant.now(),
                    "expediente",
                    "999001",
                    1L,
                    correlationId,
                    objectMapper.readTree("{\"expedienteId\":999001,\"estado\":\"EN_TRAMITE\"}")
            );

            // Publicación a través de rabbitTemplate (configurado con mandatory=true y persistent)
            rabbitTemplate.convertAndSend(
                    JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS,
                    JudicialEventRouting.ROUTING_KEY_EXPEDIENTE_REGISTRADO,
                    envelope,
                    correlationData
            );

            // Esperar confirmación del broker
            CorrelationData.Confirm confirm = correlationData.getFuture().get(5, TimeUnit.SECONDS);
            assertNotNull(confirm, "El broker debe emitir una confirmación correlacionada");
            assertTrue(confirm.isAck(), "La confirmación debe ser positiva (ACK)");
            assertNull(correlationData.getReturned(), "No debe producirse devolución de mensaje");

            // Recibir e inspeccionar deliveryMode físico
            Message received = rabbitTemplate.receive(tempQueueName, 3000);
            assertNotNull(received);
            assertEquals(MessageDeliveryMode.PERSISTENT, received.getMessageProperties().getReceivedDeliveryMode(),
                    "El mensaje físico debe portar deliveryMode=2 (PERSISTENT)");

        } finally {
            rabbitAdmin.deleteQueue(tempQueueName);
        }
    }

    // ── 5. Control Efectivo del Scheduler Outbox ─────────────────────────────
    @Test
    @Order(5)
    @DisplayName("05. Control del scheduler: enabled=false inhibe sondeo automático y enabled=true lo ejecuta")
    void test05_controlEfectivoDelScheduler() {
        // 1. Crear expediente para generar evento en PENDIENTE
        String numExp = generarNumeroExpedienteUnico();
        RegistrarExpedienteRequest req = new RegistrarExpedienteRequest(
                numExp, 2024, "AYAC", "JR", "CI", "01",
                "CIVIL - CONTRATOS", "Dr. SCHED", "Sra. SCHED"
        );
        ExpedienteResponse resp = expedienteService.registrar(req, UUID.randomUUID(), "127.0.0.1");

        List<Map<String, Object>> outboxList = jdbcTemplate.queryForList(
                "SELECT id_evento, estado_publicacion FROM outbox_event WHERE agregado_tipo = 'expediente' AND agregado_id = ?",
                String.valueOf(resp.idExpediente())
        );
        assertEquals(1, outboxList.size());
        UUID idEvento = (UUID) outboxList.get(0).get("id_evento");

        // 2. Establecer publisher.enabled = false y ejecutar scheduledPublish()
        publisherService.setEnabled(false);
        assertFalse(publisherService.isEnabled());

        publisherService.scheduledPublish(); // Simula el tick del scheduler de Spring

        // Verificar que el evento permanece PENDIENTE (el ciclo scheduled se omitió)
        OutboxEvent trasDeshabilitado = outboxEventRepository.findById(idEvento).orElseThrow();
        assertEquals(EstadoPublicacion.PENDIENTE, trasDeshabilitado.getEstadoPublicacion(),
                "Con enabled=false, scheduledPublish() no debe publicar eventos");
        assertNull(trasDeshabilitado.getPublicadoEn());

        // 3. Establecer publisher.enabled = true y ejecutar scheduledPublish()
        publisherService.setEnabled(true);
        assertTrue(publisherService.isEnabled());

        publisherService.scheduledPublish(); // Simula el tick del scheduler con publisher habilitado

        // Verificar que el evento transicionó a PUBLICADO
        OutboxEvent trasHabilitado = outboxEventRepository.findById(idEvento).orElseThrow();
        assertEquals(EstadoPublicacion.PUBLICADO, trasHabilitado.getEstadoPublicacion(),
                "Con enabled=true, scheduledPublish() debe reclamar y publicar eventos");
        assertNotNull(trasHabilitado.getPublicadoEn());

        // Restaurar estado a false para mantener aislamiento en pruebas
        publisherService.setEnabled(false);
    }

    // ── 6. Segregación de Rutas y Preservación de Eventos Preexistentes ───────
    @Test
    @Order(6)
    @DisplayName("06. Segregación de rutas: eventos de expediente no ingresan a depósitos ni a solicitudes")
    void test06_segregacionRutasYPreservacionPreexistente() throws Exception {
        // Obtener conteos previos de las tres colas principales
        QueueInformation qExpedientes = rabbitAdmin.getQueueInfo(JudicialEventRouting.QUEUE_EXPEDIENTES);
        QueueInformation qDepositos = rabbitAdmin.getQueueInfo(JudicialEventRouting.QUEUE_DEPOSITOS);
        QueueInformation qSolicitudes = rabbitAdmin.getQueueInfo(JudicialEventRouting.QUEUE_SOLICITUDES);

        int countExpBefore = qExpedientes != null ? qExpedientes.getMessageCount() : 0;
        int countDepBefore = qDepositos != null ? qDepositos.getMessageCount() : 0;
        int countSolBefore = qSolicitudes != null ? qSolicitudes.getMessageCount() : 0;

        // Publicar evento de expediente con CorrelationData y esperar confirmación del broker
        JudicialEventEnvelope envExpediente = new JudicialEventEnvelope(
                UUID.randomUUID(),
                "EXPEDIENTE_REGISTRADO",
                "2.0",
                Instant.now(),
                "expediente",
                "888001",
                1L,
                UUID.randomUUID(),
                objectMapper.createObjectNode()
        );

        CorrelationData correlationData = new CorrelationData(UUID.randomUUID().toString());
        rabbitTemplate.convertAndSend(
                JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS,
                JudicialEventRouting.ROUTING_KEY_EXPEDIENTE_REGISTRADO,
                envExpediente,
                correlationData
        );
        CorrelationData.Confirm confirm = correlationData.getFuture().get(5, TimeUnit.SECONDS);
        assertNotNull(confirm);
        assertTrue(confirm.isAck(), "La publicación del evento debe ser confirmada por el broker");

        // Breve pausa para asegurar el asentamiento del enrutamiento interno en RabbitMQ
        Thread.sleep(100);

        // Verificar que únicamente la cola de expedientes recibió el mensaje
        QueueInformation qExpAfter = rabbitAdmin.getQueueInfo(JudicialEventRouting.QUEUE_EXPEDIENTES);
        QueueInformation qDepAfter = rabbitAdmin.getQueueInfo(JudicialEventRouting.QUEUE_DEPOSITOS);
        QueueInformation qSolAfter = rabbitAdmin.getQueueInfo(JudicialEventRouting.QUEUE_SOLICITUDES);

        assertNotNull(qExpAfter);
        assertEquals(countExpBefore + 1, qExpAfter.getMessageCount(),
                "La cola de expedientes debe haber recibido exactamente 1 mensaje");

        // Las colas de depósitos y solicitudes no deben haberse visto afectadas por este enrutamiento
        assertNotNull(qDepAfter);
        assertNotNull(qSolAfter);
        assertEquals(countDepBefore, qDepAfter.getMessageCount(),
                "La cola de depósitos no debe recibir eventos con routing key judicial.expediente.*");
        assertEquals(countSolBefore, qSolAfter.getMessageCount(),
                "La cola de solicitudes no debe recibir eventos con routing key judicial.expediente.*");
    }

    // ── 7. Aislamiento Topológico de DLX y DLQ de Expedientes ─────────────────
    @Test
    @Order(7)
    @DisplayName("07. Aislamiento topológico de DLX y DLQ: enrutamiento a DLQ sin ciclos y sin afectar cola principal")
    void test07_aislamientoTopologiaDlxDlqExpedientes() {
        QueueInformation qPrincipalBefore = rabbitAdmin.getQueueInfo(JudicialEventRouting.QUEUE_EXPEDIENTES);
        int countPrincipalBefore = qPrincipalBefore != null ? qPrincipalBefore.getMessageCount() : 0;

        // Publicar mensaje directamente a la DLX de expedientes
        UUID eventId = UUID.randomUUID();
        JudicialEventEnvelope dlqEnv = new JudicialEventEnvelope(
                eventId,
                "EXPEDIENTE_REGISTRADO",
                "2.0",
                Instant.now(),
                "expediente",
                "777001",
                1L,
                UUID.randomUUID(),
                objectMapper.createObjectNode()
        );

        rabbitTemplate.convertAndSend(
                JudicialEventRouting.DLX_EXPEDIENTES,
                JudicialEventRouting.ROUTING_KEY_EXPEDIENTES_DLQ,
                dlqEnv
        );

        // Recibir de la DLQ
        Message dlqMsg = rabbitTemplate.receive(JudicialEventRouting.DLQ_EXPEDIENTES, 3000);
        assertNotNull(dlqMsg, "El mensaje debe llegar a scs.judicial.expediente-eventos.dlq");
        assertEquals(JudicialEventRouting.DLX_EXPEDIENTES, dlqMsg.getMessageProperties().getReceivedExchange());
        assertEquals(JudicialEventRouting.ROUTING_KEY_EXPEDIENTES_DLQ, dlqMsg.getMessageProperties().getReceivedRoutingKey());

        // Verificar que la cola principal no sufrió alteraciones
        QueueInformation qPrincipalAfter = rabbitAdmin.getQueueInfo(JudicialEventRouting.QUEUE_EXPEDIENTES);
        assertNotNull(qPrincipalAfter);
        assertEquals(countPrincipalBefore, qPrincipalAfter.getMessageCount(),
                "El flujo de DLQ no debe afectar la cola principal de expedientes");
    }
}
