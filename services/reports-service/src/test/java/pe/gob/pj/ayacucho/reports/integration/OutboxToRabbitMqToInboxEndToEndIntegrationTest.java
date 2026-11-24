package pe.gob.pj.ayacucho.reports.integration;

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
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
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

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * TASK-INT-06: Prueba de Integración Integral de Extremo a Extremo (E2E)
 * Recorrido validado:
 * Operación de negocio (Evento emitido) -> Publicador RabbitMQ -> Broker -> Consumidor AMQP -> Inbox (TX-1, TX-2, Deduplicación) -> Proyecciones V8
 *
 * <p>Garantías demostradas:
 * 1. El evento canónico ECST V2 emitido es enrutado por RabbitMQ hacia la cola de expedientes.
 * 2. El consumidor en reports-service procesa el mensaje con confirmación manual (MANUAL ACK).
 * 3. Se ejecuta TX-1 (recepción cruda) y TX-2 (deduplicación, candidato e integridad causal).
 * 4. Las proyecciones SQL (reports.fn_consultar_timeline_expediente y fn_consultar_resumen_expediente)
 *    reflejan inmediatamente el estado actualizado.
 * 5. Una reentrega del mismo evento físico no duplica sus efectos de negocio ni corrompe el timeline.
 * 6. La evolución a versión 2 (EXPEDIENTE_ACTUALIZADO) genera una nueva entrada monotónica en el timeline.
 * 7. La divergencia causal (mismo versionAgregado con diferente eventId) es detectada como anomalía crítica.
 * 8. Principio de mínimo privilegio: reports_app puede consultar las funciones pero no ejecutar DML directo.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("TASK-INT-06: Integración Aislada Outbox -> RabbitMQ -> Inbox -> Proyección V8")
class OutboxToRabbitMqToInboxEndToEndIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("reports_test_db")
            .withUsername("postgres")
            .withPassword("postgres_master_pass");

    @Container
    private static final RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:3-management-alpine");

    private static JdbcTemplate adminJdbcTemplate;
    private static JdbcTemplate appJdbcTemplate;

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

        // Habilitar el listener real de expedientes para recepción y consumo AMQP
        registry.add("app.rabbitmq.listener.enabled", () -> "true");
        registry.add("app.inbox.sweeper.enabled", () -> "false");
        registry.add("app.inbox.dlq-publisher.enabled", () -> "false");
    }

    @BeforeAll
    static void setUpDatabasesAndRabbitMq() throws Exception {
        // 1. Aprovisionamiento de roles y esquema en PostgreSQL 16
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

        // 2. Ejecutar todas las migraciones Flyway V1-V8 como reports_migrator
        Flyway flyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass")
                .schemas("reports")
                .locations("classpath:db/migration")
                .baselineOnMigrate(false)
                .load();
        flyway.migrate();

        // 3. Crear templates de JDBC
        adminJdbcTemplate = new JdbcTemplate(
                new DriverManagerDataSource(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass")
        );
        appJdbcTemplate = new JdbcTemplate(
                new DriverManagerDataSource(postgres.getJdbcUrl(), "reports_app", "app_pass")
        );

        // 4. Declarar Topología RabbitMQ Oficial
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
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private static final long EXPEDIENTE_ID = 77001L;
    private static final String NUMERO_EXPEDIENTE = "77001-2026-0-0501-JR-CI-01";
    private static final UUID EVENT_ID_V1 = UUID.randomUUID();
    private static final UUID CORRELATION_ID = UUID.randomUUID();

    private byte[] construirSobreCanónicoV1() throws Exception {
        ExpedienteEventPayload payload = new ExpedienteEventPayload(
                EXPEDIENTE_ID,
                NUMERO_EXPEDIENTE,
                2026,
                "0501",
                "JUZGADO_ESPECIALIZADO",
                "CIVIL",
                "01",
                "EN_TRAMITE",
                "CIVIL - CONTRATOS",
                Instant.parse("2026-11-24T10:00:00Z"),
                Instant.parse("2026-11-24T10:00:00Z"),
                1L
        );

        JudicialEventEnvelope envelope = new JudicialEventEnvelope(
                EVENT_ID_V1,
                "EXPEDIENTE_REGISTRADO",
                "2.0",
                Instant.parse("2026-11-24T10:00:00Z"),
                "expediente",
                String.valueOf(EXPEDIENTE_ID),
                1L,
                CORRELATION_ID,
                payload
        );

        return objectMapper.writeValueAsBytes(envelope);
    }

    private byte[] construirSobreCanónicoV2(UUID eventIdV2) throws Exception {
        ExpedienteEventPayload payload = new ExpedienteEventPayload(
                EXPEDIENTE_ID,
                NUMERO_EXPEDIENTE,
                2026,
                "0501",
                "JUZGADO_ESPECIALIZADO",
                "CIVIL",
                "01",
                "CONCLUIDO",
                "CIVIL - CONTRATOS",
                Instant.parse("2026-11-24T10:00:00Z"),
                Instant.parse("2026-11-24T11:00:00Z"),
                2L
        );

        JudicialEventEnvelope envelope = new JudicialEventEnvelope(
                eventIdV2,
                "EXPEDIENTE_ACTUALIZADO",
                "2.0",
                Instant.parse("2026-11-24T11:00:00Z"),
                "expediente",
                String.valueOf(EXPEDIENTE_ID),
                2L,
                CORRELATION_ID,
                payload
        );

        return objectMapper.writeValueAsBytes(envelope);
    }

    // ───────────────────────────────────────────────────────────────────
    // CASO 1: Flujo Extremo a Extremo Inicial (Publicación -> Consumo -> Proyección)
    // ───────────────────────────────────────────────────────────────────
    @Test
    @Order(1)
    @DisplayName("1. Recorrido Integral: Publicación RabbitMQ -> Consumo AMQP -> Inbox -> Proyección V8 (Timeline y Resumen)")
    void test01_recorridoIntegralPublicacionConsumoProyeccion() throws Exception {
        byte[] payloadBytes = construirSobreCanónicoV1();

        // 1. Publicar a RabbitMQ con la routing key canónica y modo persistente
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setContentEncoding(StandardCharsets.UTF_8.name());
        props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        props.setMessageId("msg-" + EVENT_ID_V1);
        Message message = new Message(payloadBytes, props);

        rabbitTemplate.send("scs.judicial.events", "judicial.expediente.registrado", message);

        // 2. Esperar que el consumidor AMQP reciba el mensaje, ejecute TX-1 y TX-2, y confirme con ACK
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> {
            Integer countRx = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM reports.inbox_recepcion_amqp WHERE event_id_declarado = ? AND estado_recepcion = 'PROCESADO'",
                    Integer.class, EVENT_ID_V1
            );
            assertThat(countRx).isEqualTo(1);

            Integer countDedup = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM reports.inbox_deduplicacion WHERE event_id = ? AND estado_inbox = 'PROCESADO'",
                    Integer.class, EVENT_ID_V1
            );
            assertThat(countDedup).isEqualTo(1);

            Integer countCand = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM reports.evento_candidato WHERE event_id = ? AND aggregate_id = ? AND aggregate_version = 1",
                    Integer.class, EVENT_ID_V1, String.valueOf(EXPEDIENTE_ID)
            );
            assertThat(countCand).isEqualTo(1);
        });

        // 3. Validar Proyección V8: Timeline del expediente vía reports.fn_consultar_timeline_expediente()
        List<Map<String, Object>> timeline = appJdbcTemplate.queryForList(
                "SELECT aggregate_version, numero_expediente, distrito_judicial, tipo_organo, especialidad, " +
                "       numero_juzgado, estado, materia, causal_status " +
                "FROM reports.fn_consultar_timeline_expediente(?)",
                EXPEDIENTE_ID
        );

        assertThat(timeline).hasSize(1);
        Map<String, Object> version1 = timeline.get(0);
        assertThat(((Number) version1.get("aggregate_version")).longValue()).isEqualTo(1L);
        assertThat(version1.get("numero_expediente")).isEqualTo(NUMERO_EXPEDIENTE);
        assertThat(version1.get("distrito_judicial")).isEqualTo("0501");
        assertThat(version1.get("tipo_organo")).isEqualTo("JUZGADO_ESPECIALIZADO");
        assertThat(version1.get("especialidad")).isEqualTo("CIVIL");
        assertThat(version1.get("numero_juzgado")).isEqualTo("01");
        assertThat(version1.get("estado")).isEqualTo("EN_TRAMITE");
        assertThat(version1.get("materia")).isEqualTo("CIVIL - CONTRATOS");
        assertThat(version1.get("causal_status")).isEqualTo("PENDIENTE");

        // 4. Validar Proyección V8: Resumen del expediente vía reports.fn_consultar_resumen_expediente()
        List<Map<String, Object>> resumen = appJdbcTemplate.queryForList(
                "SELECT expediente_id, numero_expediente, estado_actual, ultima_version, total_versiones, " +
                "       primera_version, es_historial_completo, tiene_anomalias " +
                "FROM reports.fn_consultar_resumen_expediente(?)",
                EXPEDIENTE_ID
        );

        assertThat(resumen).hasSize(1);
        Map<String, Object> res1 = resumen.get(0);
        assertThat(((Number) res1.get("expediente_id")).longValue()).isEqualTo(EXPEDIENTE_ID);
        assertThat(res1.get("numero_expediente")).isEqualTo(NUMERO_EXPEDIENTE);
        assertThat(res1.get("estado_actual")).isEqualTo("EN_TRAMITE");
        assertThat(((Number) res1.get("ultima_version")).longValue()).isEqualTo(1L);
        assertThat(((Number) res1.get("total_versiones")).longValue()).isEqualTo(1L);
        assertThat(((Number) res1.get("primera_version")).longValue()).isEqualTo(1L);
        assertThat(res1.get("es_historial_completo")).isEqualTo(true);
        assertThat(res1.get("tiene_anomalias")).isEqualTo(false);
    }

    // ───────────────────────────────────────────────────────────────────
    // CASO 2: Reentrega Idéntica (Idempotencia y Preservación de Proyecciones)
    // ───────────────────────────────────────────────────────────────────
    @Test
    @Order(2)
    @DisplayName("2. Reentrega Idéntica: Reconoce duplicado exacto, confirma con ACK y no duplica efectos ni corrompe timeline")
    void test02_reentregaIdenticaNoDuplicaEfectos() throws Exception {
        byte[] payloadBytes = construirSobreCanónicoV1();

        // Reenviar exactamente el mismo mensaje a RabbitMQ
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setContentEncoding(StandardCharsets.UTF_8.name());
        props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        props.setMessageId("msg-reentrega-" + EVENT_ID_V1);
        Message message = new Message(payloadBytes, props);

        rabbitTemplate.send("scs.judicial.events", "judicial.expediente.registrado", message);

        // Esperar que la recepción número 2 sea procesada
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> {
            Integer totalRx = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM reports.inbox_recepcion_amqp WHERE event_id_declarado = ?",
                    Integer.class, EVENT_ID_V1
            );
            assertThat(totalRx).isEqualTo(2);

            Integer rxProcesadas = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM reports.inbox_recepcion_amqp WHERE event_id_declarado = ? AND estado_recepcion = 'PROCESADO'",
                    Integer.class, EVENT_ID_V1
            );
            assertThat(rxProcesadas).isEqualTo(2);
        });

        // Comprobar que en deduplicación se conserva 1 solo registro con 1 intento
        Integer countDedup = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.inbox_deduplicacion WHERE event_id = ?",
                Integer.class, EVENT_ID_V1
        );
        assertThat(countDedup).isEqualTo(1);

        // Comprobar que en evento_candidato NO se duplicaron filas
        Integer countCand = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.evento_candidato WHERE aggregate_id = ?",
                Integer.class, String.valueOf(EXPEDIENTE_ID)
        );
        assertThat(countCand).isEqualTo(1);

        // Comprobar que el timeline de proyección sigue devolviendo exactamente 1 versión
        List<Map<String, Object>> timeline = appJdbcTemplate.queryForList(
                "SELECT aggregate_version FROM reports.fn_consultar_timeline_expediente(?)",
                EXPEDIENTE_ID
        );
        assertThat(timeline).hasSize(1);
    }

    // ───────────────────────────────────────────────────────────────────
    // CASO 3: Evolución Causal Monotónica (v=2 EXPEDIENTE_ACTUALIZADO)
    // ───────────────────────────────────────────────────────────────────
    @Test
    @Order(3)
    @DisplayName("3. Evolución Causal Monotónica: Procesa versión 2 (EXPEDIENTE_ACTUALIZADO) y actualiza timeline ordenado")
    void test03_evolucionCausalVersionDosActualizaTimeline() throws Exception {
        UUID eventIdV2 = UUID.randomUUID();
        byte[] payloadV2 = construirSobreCanónicoV2(eventIdV2);

        // Publicar versión 2
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setContentEncoding(StandardCharsets.UTF_8.name());
        props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        props.setMessageId("msg-" + eventIdV2);
        Message message = new Message(payloadV2, props);

        rabbitTemplate.send("scs.judicial.events", "judicial.expediente.actualizado", message);

        // Esperar procesamiento de versión 2
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> {
            Integer countV2 = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM reports.evento_candidato WHERE event_id = ? AND aggregate_version = 2",
                    Integer.class, eventIdV2
            );
            assertThat(countV2).isEqualTo(1);
        });

        // Validar Timeline V8 completo: 2 versiones en orden monotónico
        List<Map<String, Object>> timeline = appJdbcTemplate.queryForList(
                "SELECT aggregate_version, estado, causal_status FROM reports.fn_consultar_timeline_expediente(?) ORDER BY aggregate_version ASC",
                EXPEDIENTE_ID
        );

        assertThat(timeline).hasSize(2);
        assertThat(((Number) timeline.get(0).get("aggregate_version")).longValue()).isEqualTo(1L);
        assertThat(timeline.get(0).get("estado")).isEqualTo("EN_TRAMITE");
        assertThat(timeline.get(0).get("causal_status")).isEqualTo("PENDIENTE");

        assertThat(((Number) timeline.get(1).get("aggregate_version")).longValue()).isEqualTo(2L);
        assertThat(timeline.get(1).get("estado")).isEqualTo("CONCLUIDO");
        assertThat(timeline.get(1).get("causal_status")).isEqualTo("PENDIENTE");

        // Validar Resumen V8: refleja última versión = 2 y estado_actual = "CONCLUIDO"
        Map<String, Object> resumen = appJdbcTemplate.queryForMap(
                "SELECT estado_actual, ultima_version, total_versiones, es_historial_completo, tiene_anomalias " +
                "FROM reports.fn_consultar_resumen_expediente(?)",
                EXPEDIENTE_ID
        );

        assertThat(resumen.get("estado_actual")).isEqualTo("CONCLUIDO");
        assertThat(((Number) resumen.get("ultima_version")).longValue()).isEqualTo(2L);
        assertThat(((Number) resumen.get("total_versiones")).longValue()).isEqualTo(2L);
        assertThat(resumen.get("es_historial_completo")).isEqualTo(true);
        assertThat(resumen.get("tiene_anomalias")).isEqualTo(false);
    }

    // ───────────────────────────────────────────────────────────────────
    // CASO 4: Colisión Causal (Versión Repetida con Divergencia de Identidad)
    // ───────────────────────────────────────────────────────────────────
    @Test
    @Order(4)
    @DisplayName("4. Detección de Colisión Causal: Versión 2 repetida con diferente eventId -> genera anomalía crítica y actualiza flags de resumen")
    void test04_colisionCausalGeneraAnomalia() throws Exception {
        UUID eventIdConflicto = UUID.randomUUID();
        // Construir versión 2 con eventId diferente (simulando conflicto o bifurcación causal)
        byte[] payloadConflicto = construirSobreCanónicoV2(eventIdConflicto);

        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setContentEncoding(StandardCharsets.UTF_8.name());
        props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        props.setMessageId("msg-conflict-" + eventIdConflicto);
        Message message = new Message(payloadConflicto, props);

        rabbitTemplate.send("scs.judicial.events", "judicial.expediente.actualizado", message);

        // Esperar detección de anomalía
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> {
            Integer anomalias = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM reports.anomalia_evento WHERE aggregate_id = ? AND tipo_anomalia = 'CONFLICTO_CAUSAL_VERSION'",
                    Integer.class, String.valueOf(EXPEDIENTE_ID)
            );
            assertThat(anomalias).isGreaterThanOrEqualTo(1);
        });

        // Validar que el Resumen V8 detecta la existencia de anomalías
        Map<String, Object> resumen = appJdbcTemplate.queryForMap(
                "SELECT tiene_anomalias FROM reports.fn_consultar_resumen_expediente(?)",
                EXPEDIENTE_ID
        );
        assertThat(resumen.get("tiene_anomalias")).isEqualTo(true);
    }

    // ───────────────────────────────────────────────────────────────────
    // CASO 5: Mínimo Privilegio de reports_app en Entorno Integrado
    // ───────────────────────────────────────────────────────────────────
    @Test
    @Order(5)
    @DisplayName("5. Principio de Mínimo Privilegio: reports_app puede consultar funciones V8 pero tiene prohibido DML directo")
    void test05_minimoPrivilegioReportsApp() {
        // Consultas autorizadas
        assertThat(appJdbcTemplate.queryForList("SELECT * FROM reports.fn_consultar_metricas_anomalias()")).isNotEmpty();
        assertThat(appJdbcTemplate.queryForList("SELECT * FROM reports.fn_consultar_timeline_expediente(?)", EXPEDIENTE_ID)).isNotEmpty();

        // Operaciones DML directas prohibidas
        assertThatThrownBy(() -> appJdbcTemplate.execute("SELECT * FROM reports.inbox_deduplicacion LIMIT 1"))
                .hasStackTraceContaining("permission denied");

        assertThatThrownBy(() -> appJdbcTemplate.execute("DELETE FROM reports.evento_candidato"))
                .hasStackTraceContaining("permission denied");

        assertThatThrownBy(() -> appJdbcTemplate.execute("CREATE TABLE reports.malicious_test (id INT)"))
                .hasStackTraceContaining("permission denied");
    }
}
