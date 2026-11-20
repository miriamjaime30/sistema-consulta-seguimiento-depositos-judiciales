package pe.gob.pj.ayacucho.reports.infrastructure.amqp;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.MessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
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
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas de Integración: Protección y Recuperación de Listener ante Caída de PostgreSQL en TX-1")
class ListenerPostgreSqlOutageProtectionIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("reports_test_db")
            .withUsername("postgres")
            .withPassword("postgres_test_pass");

    @Container
    private static final RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:3-management-alpine");

    private static JdbcTemplate adminJdbcTemplate;
    private static RabbitAdmin rabbitAdmin;

    @DynamicPropertySource
    static void configureDynamicProperties(DynamicPropertyRegistry registry) {
        // Conexión JDBC con timeouts reducidos para detectar cortes de socket inmediatamente
        registry.add("spring.datasource.url", () -> postgres.getJdbcUrl() + "?connectTimeout=2&socketTimeout=2");
        registry.add("spring.datasource.username", () -> "reports_app");
        registry.add("spring.datasource.password", () -> "app_pass");
        registry.add("spring.datasource.hikari.connection-timeout", () -> "2000");
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "5");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "0");
        registry.add("spring.datasource.hikari.initialization-fail-timeout", () -> "-1");
        registry.add("spring.flyway.enabled", () -> "false");

        registry.add("spring.rabbitmq.host", rabbitmq::getHost);
        registry.add("spring.rabbitmq.port", rabbitmq::getAmqpPort);
        registry.add("spring.rabbitmq.username", rabbitmq::getAdminUsername);
        registry.add("spring.rabbitmq.password", rabbitmq::getAdminPassword);

        // Habilitar el listener y la protección con intervalos ágiles para pruebas
        registry.add("app.rabbitmq.listener.enabled", () -> "true");
        registry.add("app.rabbitmq.listener.id", () -> "expedienteEventoListenerContainer");
        registry.add("app.rabbitmq.listener.protection.enabled", () -> "true");
        registry.add("app.rabbitmq.listener.protection.initial-interval-ms", () -> "500");
        registry.add("app.rabbitmq.listener.protection.multiplier", () -> "2.0");
        registry.add("app.rabbitmq.listener.protection.max-interval-ms", () -> "4000");
        registry.add("app.rabbitmq.listener.protection.jitter-ratio", () -> "0.1");
        registry.add("app.rabbitmq.listener.protection.ping-timeout-ms", () -> "1000");

        registry.add("app.inbox.sweeper.enabled", () -> "false");
        registry.add("app.inbox.dlq-publisher.enabled", () -> "false");
    }

    @BeforeAll
    static void setUpDatabaseAndBroker() throws Exception {
        // 1. Crear roles y permisos PostgreSQL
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

        adminJdbcTemplate = new JdbcTemplate(
                new DriverManagerDataSource(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass")
        );

        // 3. Declarar topología RabbitMQ
        CachingConnectionFactory cf = new CachingConnectionFactory(rabbitmq.getHost(), rabbitmq.getAmqpPort());
        cf.setUsername(rabbitmq.getAdminUsername());
        cf.setPassword(rabbitmq.getAdminPassword());
        rabbitAdmin = new RabbitAdmin(cf);

        TopicExchange eventsExchange = ExchangeBuilder.topicExchange("scs.judicial.events").durable(true).build();
        TopicExchange dlxExchange = ExchangeBuilder.topicExchange("scs.judicial.expediente.dlx").durable(true).build();

        Queue queue = QueueBuilder.durable("scs.judicial.expediente-eventos.queue")
                .deadLetterExchange("scs.judicial.expediente.dlx")
                .deadLetterRoutingKey("judicial.expediente.dlq")
                .build();
        Queue dlq = QueueBuilder.durable("scs.judicial.expediente-eventos.dlq").build();

        rabbitAdmin.declareExchange(eventsExchange);
        rabbitAdmin.declareExchange(dlxExchange);
        rabbitAdmin.declareQueue(queue);
        rabbitAdmin.declareQueue(dlq);
        rabbitAdmin.declareBinding(BindingBuilder.bind(queue).to(eventsExchange).with("judicial.expediente.*"));
        rabbitAdmin.declareBinding(BindingBuilder.bind(dlq).to(dlxExchange).with("judicial.expediente.dlq"));
    }

    @AfterAll
    static void tearDown() {
        // Asegurarse de que el contenedor de PostgreSQL no quede pausado
        try {
            postgres.getDockerClient().unpauseContainerCmd(postgres.getContainerId()).exec();
        } catch (Exception ignored) {
        }
    }

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private RabbitListenerEndpointRegistry registry;

    @Autowired
    private ListenerProtectionService listenerProtectionService;

    @Autowired
    private ObjectMapper objectMapper;

    private byte[] crearEnvelopeBytes(UUID eventId, String expediente, long version, long expedienteId) throws Exception {
        ExpedienteEventPayload payload = new ExpedienteEventPayload(
                expedienteId,
                expediente,
                2026,
                "0501",
                "JUZGADO_ESPECIALIZADO",
                "CIVIL",
                "01",
                "TRAMITE",
                "PAGO_DEPOSITOS",
                Instant.parse("2026-11-20T10:00:00Z"),
                Instant.parse("2026-11-20T10:00:00Z"),
                version
        );

        JudicialEventEnvelope envelope = new JudicialEventEnvelope(
                eventId,
                "ExpedienteRegistradoEvent",
                "2.0",
                Instant.parse("2026-11-20T10:00:00Z"),
                "expediente",
                expediente,
                version,
                UUID.randomUUID(),
                payload
        );

        return objectMapper.writeValueAsBytes(envelope);
    }

    private void publicarMensaje(String routingKey, byte[] payload) {
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setReceivedRoutingKey(routingKey);
        rabbitTemplate.send("scs.judicial.events", routingKey, new Message(payload, props));
    }

    private int obtenerMensajesEnCola(String queueName) {
        Properties props = rabbitAdmin.getQueueProperties(queueName);
        if (props == null) return 0;
        Object count = props.get(RabbitAdmin.QUEUE_MESSAGE_COUNT);
        return count != null ? (Integer) count : 0;
    }

    private void pausarPostgreSQL() {
        postgres.getDockerClient().pauseContainerCmd(postgres.getContainerId()).exec();
    }

    private void reanudarPostgreSQL() {
        postgres.getDockerClient().unpauseContainerCmd(postgres.getContainerId()).exec();
    }

    // ═══════════════════════════════════════════════════════════════════
    // CASO A — PostgreSQL Disponible (Camino Feliz)
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(1)
    @DisplayName("Caso A: PostgreSQL disponible — listener procesa evento válido, TX-1 y TX-2 confirman en PROCESADO")
    void casoA_postgreSqlDisponibleProcesamientoNormal() throws Exception {
        UUID eventId = UUID.randomUUID();
        String expediente = "00500-2026-0-0501-JR-CI-01";
        byte[] rawBytes = crearEnvelopeBytes(eventId, expediente, 1L, 5001L);

        publicarMensaje("judicial.expediente.registrado", rawBytes);

        // Esperar procesamiento
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            Integer estadoRx = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM reports.inbox_recepcion_amqp WHERE event_id_declarado = ? AND estado_recepcion = 'PROCESADO'",
                    Integer.class, eventId);
            assertThat(estadoRx).isEqualTo(1);

            Integer countCandidato = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM reports.evento_candidato WHERE event_id = ?",
                    Integer.class, eventId);
            assertThat(countCandidato).isEqualTo(1);
        });

        // La cola debe estar vacía (ACK emitido)
        assertThat(obtenerMensajesEnCola("scs.judicial.expediente-eventos.queue")).isEqualTo(0);
        assertThat(listenerProtectionService.isSuspended()).isFalse();
        assertThat(listenerProtectionService.getConsecutiveFailures()).isEqualTo(0);
    }

    // ═══════════════════════════════════════════════════════════════════
    // CASO B — PostgreSQL Indisponible durante TX-1 (Anti-NACK Storm)
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(2)
    @DisplayName("Caso B: PostgreSQL indisponible en TX-1 — detiene listener, no pierde mensaje y previene NACK storm")
    void casoB_postgreSqlIndisponibleSuspendeListenerYPreservaMensaje() throws Exception {
        UUID eventId = UUID.randomUUID();
        String expediente = "00501-2026-0-0501-JR-CI-01";
        byte[] rawBytes = crearEnvelopeBytes(eventId, expediente, 1L, 5002L);

        // 1. Simular indisponibilidad real pausando el contenedor de PostgreSQL
        pausarPostgreSQL();

        try {
            // 2. Publicar mensaje a RabbitMQ
            publicarMensaje("judicial.expediente.registrado", rawBytes);

            // 3. Verificar que el servicio de protección se activa al fallar TX-1
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                assertThat(listenerProtectionService.isSuspended()).isTrue();
            });

            // 4. Verificar que el contenedor de escucha fue detenido
            MessageListenerContainer container = registry.getListenerContainer("expedienteEventoListenerContainer");
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                assertThat(container.isRunning()).isFalse();
            });

            // 5. Verificar que el mensaje NO se perdió ni fue ACKed ni fue a DLQ
            // Permanece listo en la cola de RabbitMQ
            int mensajesEnCola = obtenerMensajesEnCola("scs.judicial.expediente-eventos.queue");
            assertThat(mensajesEnCola).isEqualTo(1);
            assertThat(obtenerMensajesEnCola("scs.judicial.expediente-eventos.dlq")).isEqualTo(0);

            // 6. Verificar ausencia de tormenta de NACK: esperar 2 segundos y comprobar que el mensaje sigue listo en 1
            Thread.sleep(2000);
            assertThat(obtenerMensajesEnCola("scs.judicial.expediente-eventos.queue")).isEqualTo(1);

        } finally {
            // Reanudar para los casos siguientes
            reanudarPostgreSQL();
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // CASO C — Indisponibilidad Prolongada y Progresión de Backoff
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(3)
    @DisplayName("Caso C: Indisponibilidad prolongada — intervalos crecen progresivamente y no hay reinicios concurrentes")
    void casoC_indisponibilidadProlongadaBackoffProgresivo() throws Exception {
        // Simular caída prolongada
        pausarPostgreSQL();

        try {
            // Invocar intento de recuperación mientras la BD sigue caída
            listenerProtectionService.intentarRecuperacion();

            int fallos1 = listenerProtectionService.getConsecutiveFailures();
            long backoff1 = listenerProtectionService.getUltimoBackoffCalculadoMs();

            assertThat(fallos1).isGreaterThanOrEqualTo(1);
            assertThat(backoff1).isGreaterThanOrEqualTo(450L); // ~500ms con jitter

            // Ejecutar otro intento de recuperación con BD aún caída
            listenerProtectionService.intentarRecuperacion();

            int fallos2 = listenerProtectionService.getConsecutiveFailures();
            long backoff2 = listenerProtectionService.getUltimoBackoffCalculadoMs();

            assertThat(fallos2).isGreaterThan(fallos1);
            assertThat(backoff2).isGreaterThan(backoff1);

            // El listener debe permanecer detenido
            MessageListenerContainer container = registry.getListenerContainer("expedienteEventoListenerContainer");
            assertThat(container.isRunning()).isFalse();

        } finally {
            reanudarPostgreSQL();
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // CASO D — Recuperación de PostgreSQL y Reanudación Automática
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(4)
    @DisplayName("Caso D: Recuperación de PostgreSQL — reactiva listener, procesa mensaje pendiente y confirma sin duplicados")
    void casoD_recuperacionPostgreSqlReanudaConsumoExitoso() {
        // Asegurarse de que PostgreSQL está activo
        assertThat(listenerProtectionService.isDatabaseAvailable()).isTrue();

        // Disparar o esperar el ciclo de recuperación
        listenerProtectionService.intentarRecuperacion();

        MessageListenerContainer container = registry.getListenerContainer("expedienteEventoListenerContainer");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(container.isRunning()).isTrue();
        });

        // El mensaje que había quedado pendiente del Caso B debe procesarse exitosamente
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(obtenerMensajesEnCola("scs.judicial.expediente-eventos.queue")).isEqualTo(0);
        });

        // Verificar que en base de datos quedó confirmado con 1 solo candidato y estado PROCESADO
        Integer count = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.evento_candidato WHERE aggregate_id = '00501-2026-0-0501-JR-CI-01'",
                Integer.class);
        assertThat(count).isEqualTo(1);

        assertThat(listenerProtectionService.isSuspended()).isFalse();
        assertThat(listenerProtectionService.getConsecutiveFailures()).isEqualTo(0);
    }

    // ═══════════════════════════════════════════════════════════════════
    // CASO E — Fallos Consecutivos y Ciclos Múltiples de Recuperación
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(5)
    @DisplayName("Caso E: Ciclos múltiples de caída y recuperación — backoff se restablece limpiamente en cada recuperación")
    void casoE_ciclosMultiplesCaidaYRecuperacion() throws Exception {
        UUID eventId = UUID.randomUUID();
        String expediente = "00502-2026-0-0501-JR-CI-01";
        byte[] rawBytes = crearEnvelopeBytes(eventId, expediente, 1L, 5003L);

        // Primera caída del ciclo E
        pausarPostgreSQL();
        try {
            publicarMensaje("judicial.expediente.registrado", rawBytes);

            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                assertThat(listenerProtectionService.isSuspended()).isTrue();
            });
        } finally {
            reanudarPostgreSQL();
        }

        // Recuperar tras la primera caída
        listenerProtectionService.intentarRecuperacion();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(obtenerMensajesEnCola("scs.judicial.expediente-eventos.queue")).isEqualTo(0);
        });

        assertThat(listenerProtectionService.isSuspended()).isFalse();
        assertThat(listenerProtectionService.getConsecutiveFailures()).isEqualTo(0);

        // Segunda caída del ciclo E con otro mensaje
        UUID eventId2 = UUID.randomUUID();
        String expediente2 = "00503-2026-0-0501-JR-CI-01";
        byte[] rawBytes2 = crearEnvelopeBytes(eventId2, expediente2, 1L, 5004L);

        pausarPostgreSQL();
        try {
            publicarMensaje("judicial.expediente.registrado", rawBytes2);

            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                assertThat(listenerProtectionService.isSuspended()).isTrue();
            });
        } finally {
            reanudarPostgreSQL();
        }

        // Recuperar tras la segunda caída
        listenerProtectionService.intentarRecuperacion();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(obtenerMensajesEnCola("scs.judicial.expediente-eventos.queue")).isEqualTo(0);
        });

        Integer count2 = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reports.evento_candidato WHERE event_id = ?",
                Integer.class, eventId2);
        assertThat(count2).isEqualTo(1);
    }

    // ═══════════════════════════════════════════════════════════════════
    // CASO F — Errores Terminales y Transitorios de TX-2
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(6)
    @DisplayName("Caso F: Errores terminales de TX-2 no activan suspensión de listener y confirman a DLQ Outbox")
    void casoF_erroresTerminalesNoSuspendenListener() {
        UUID eventId = UUID.randomUUID();
        // Carga malformada (no cumple schema)
        String jsonInvalido = "{\"eventId\":\"" + eventId + "\",\"eventType\":\"Incompleto\"}";
        byte[] rawBytes = jsonInvalido.getBytes(StandardCharsets.UTF_8);

        publicarMensaje("judicial.expediente.registrado", rawBytes);

        // Esperar que se procese como anomalía terminal
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            Integer countAnomalia = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM reports.anomalia_evento WHERE event_id = ? AND tipo_anomalia = 'VIOLACION_SCHEMA_ECST'",
                    Integer.class, eventId);
            assertThat(countAnomalia).isEqualTo(1);
        });

        // La cola queda vacía (ACK emitido tras persistir anomalía y DLQ outbox)
        assertThat(obtenerMensajesEnCola("scs.judicial.expediente-eventos.queue")).isEqualTo(0);

        // La protección del listener NO debe activarse porque no fue una caída de base de datos
        assertThat(listenerProtectionService.isSuspended()).isFalse();
        assertThat(listenerProtectionService.getConsecutiveFailures()).isEqualTo(0);
    }
}
