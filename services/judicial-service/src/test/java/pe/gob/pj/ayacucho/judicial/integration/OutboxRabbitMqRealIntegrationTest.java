package pe.gob.pj.ayacucho.judicial.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.GetResponse;
import org.junit.jupiter.api.*;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.judicial.consumer.DepositoEventoConsumer;
import pe.gob.pj.ayacucho.judicial.consumer.IdempotentConsumerService;
import pe.gob.pj.ayacucho.judicial.consumer.SolicitudEventoConsumer;
import pe.gob.pj.ayacucho.judicial.shared.domain.EstadoPublicacion;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventEnvelope;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventRouting;
import pe.gob.pj.ayacucho.judicial.shared.metrics.OutboxMetrics;
import pe.gob.pj.ayacucho.judicial.shared.repository.MensajeConsumidoRepository;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;
import pe.gob.pj.ayacucho.judicial.shared.service.FullJitterBackoff;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxPublisherService;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxSweeperService;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Suite de pruebas de integración reales de Transactional Outbox y RabbitMQ (TASK-JUD-04).
 * Ejecuta contra PostgreSQL 16 y RabbitMQ aislados mediante Testcontainers.
 * Cubre los 15 escenarios obligatorios del diseño aprobado en TASK-JUD-04-R2.
 */
@SpringBootTest
@ActiveProfiles("postgres")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class OutboxRabbitMqRealIntegrationTest {

    private static final String POSTGRES_APP_PASSWORD = "judicial_app_test_pass";
    private static final String RABBIT_TEST_USER = "judicial_test";
    private static final String RABBIT_TEST_PASSWORD = "judicial_test_pass";
    private static final String RABBIT_TEST_VHOST = "/judicial-test";
    private static final String REDELIVERY_QUEUE = "scs.judicial.test-redelivery.queue";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_outbox_test")
            .withUsername("judicial_admin")
            .withPassword("judicial_admin_pass");

    @Container
    private static final RabbitMQContainer RABBITMQ = new RabbitMQContainer("rabbitmq:3.13-management-alpine")
            .withVhost(RABBIT_TEST_VHOST)
            .withUser(RABBIT_TEST_USER, RABBIT_TEST_PASSWORD)
            .withPermission(RABBIT_TEST_VHOST, RABBIT_TEST_USER, ".*", ".*", ".*");

    @DynamicPropertySource
    static void configureContainerProperties(DynamicPropertyRegistry registry) {
        prepareDatabaseRole();
        if (!RABBITMQ.isRunning()) {
            RABBITMQ.start();
        }

        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("spring.rabbitmq.host", RABBITMQ::getHost);
        registry.add("spring.rabbitmq.port", RABBITMQ::getAmqpPort);
        registry.add("spring.rabbitmq.username", () -> RABBIT_TEST_USER);
        registry.add("spring.rabbitmq.password", () -> RABBIT_TEST_PASSWORD);
        registry.add("spring.rabbitmq.virtual-host", () -> RABBIT_TEST_VHOST);
        registry.add("app.outbox.publisher.enabled", () -> false);
        registry.add("app.outbox.publisher.fixed-delay-ms", () -> 86_400_000);
        registry.add("app.outbox.sweeper.fixed-delay-ms", () -> 86_400_000);
    }

    private static void prepareDatabaseRole() {
        if (!POSTGRES.isRunning()) {
            POSTGRES.start();
        }
        try (java.sql.Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE ROLE judicial_app LOGIN PASSWORD '" + POSTGRES_APP_PASSWORD + "'");
        } catch (SQLException failure) {
            throw new IllegalStateException("No se pudo crear judicial_app antes de inicializar Spring/Flyway", failure);
        }
    }

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private OutboxPublisherService publisherService;

    @Autowired
    private OutboxSweeperService sweeperService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private MensajeConsumidoRepository mensajeConsumidoRepository;

    @Autowired
    private IdempotentConsumerService idempotentConsumerService;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private FullJitterBackoff jitterBackoff;

    @Autowired
    private OutboxMetrics outboxMetrics;

    @Autowired
    private io.micrometer.core.instrument.MeterRegistry meterRegistry;

    @Autowired
    private RabbitListenerEndpointRegistry listenerRegistry;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;
    private RabbitAdmin rabbitAdmin;
    private final Set<UUID> testOutboxEventIds = new LinkedHashSet<>();
    private final Set<pe.gob.pj.ayacucho.judicial.shared.domain.MensajeConsumidoId> testConsumptionIds = new LinkedHashSet<>();

    @BeforeAll
    void verifyInfrastructureAndMigration() {
        assertTrue(POSTGRES.isRunning(), "PostgreSQL Testcontainer debe estar activo antes del contexto");
        assertTrue(RABBITMQ.isRunning(), "RabbitMQ Testcontainer debe estar activo antes del contexto");
        assertEquals(RABBIT_TEST_VHOST,
                ((org.springframework.amqp.rabbit.connection.CachingConnectionFactory) rabbitTemplate.getConnectionFactory()).getVirtualHost(),
                "Spring debe conectarse al virtual host aislado");
        rabbitAdmin = new RabbitAdmin(rabbitTemplate);
        rabbitAdmin.initialize();
        assertNotNull(rabbitAdmin.getQueueProperties(JudicialEventRouting.QUEUE_DEPOSITOS));
        assertNotNull(rabbitAdmin.getQueueProperties(JudicialEventRouting.DLQ_DEPOSITOS));

        Integer appliedMigrations = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM flyway_schema_history
                WHERE success = TRUE
                  AND version IN ('1', '2', '3', '4', '5', '6', '7', '8', '9', '10', '11', '12', '13')
                """, Integer.class);
        assertEquals(13, appliedMigrations, "Spring Flyway debe aplicar V1–V13 en PostgreSQL 16");
        Boolean v13Succeeded = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = '13'", Boolean.class);
        assertEquals(Boolean.TRUE, v13Succeeded, "V13 debe figurar como exitosa");
    }

    @AfterAll
    void stopSpringBeforeContainers() {
        listenerRegistry.stop();
        assertFalse(listenerRegistry.isRunning(), "Los listeners deben detenerse antes de RabbitMQ");
    }

    @BeforeEach
    void setUp() {
        this.transactionTemplate = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        this.rabbitAdmin = new RabbitAdmin(rabbitTemplate);
        this.testOutboxEventIds.clear();
        this.testConsumptionIds.clear();
    }

    @AfterEach
    void cleanOnlyTestRecords() {
        for (pe.gob.pj.ayacucho.judicial.shared.domain.MensajeConsumidoId id : testConsumptionIds) {
            mensajeConsumidoRepository.deleteById(id);
        }
        for (UUID id : testOutboxEventIds) {
            outboxEventRepository.deleteById(id);
        }
    }

    private void trackOutboxEvent(UUID eventId) {
        testOutboxEventIds.add(eventId);
    }

    private void trackConsumption(String consumerId, UUID eventId) {
        testConsumptionIds.add(new pe.gob.pj.ayacucho.judicial.shared.domain.MensajeConsumidoId(consumerId, eventId));
    }

    private void awaitConsumption(String consumerId, UUID eventId) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!mensajeConsumidoRepository.existsById_ConsumidorIdAndId_IdEvento(consumerId, eventId)
                && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertTrue(mensajeConsumidoRepository.existsById_ConsumidorIdAndId_IdEvento(consumerId, eventId),
                "El listener debe confirmar en PostgreSQL el evento propio " + eventId);
    }

    // ── 1. Publicación Exitosa con ACK Correlacionado ─────────────────────────
    @Test
    @DisplayName("01. Publicación exitosa de evento hacia RabbitMQ con confirmación ACK correlacionada")
    void test01_publicacionExitosaConAck() throws Exception {
        UUID correlationId = UUID.randomUUID();
        OutboxEvent evento = outboxService.registrarEvento(
                "DEPOSITO_REGISTRADO",
                "deposito_judicial",
                "2001",
                "{\"idDeposito\":2001,\"monto\":1500.50}",
                correlationId
        );
        trackOutboxEvent(evento.getIdEvento());
        assertNotNull(evento.getIdEvento());
        assertEquals(EstadoPublicacion.PENDIENTE, evento.getEstadoPublicacion());

        // Ejecutar publicación
        int publicados = publisherService.publicarEventosPendientes();
        assertEquals(1, publicados, "El publisher debe procesar únicamente el evento propio de esta prueba");

        // Verificar estado persistido en PostgreSQL
        Optional<OutboxEvent> optPublicado = outboxEventRepository.findById(evento.getIdEvento());
        assertTrue(optPublicado.isPresent());
        OutboxEvent persistido = optPublicado.get();

        assertEquals(EstadoPublicacion.PUBLICADO, persistido.getEstadoPublicacion());
        assertNotNull(persistido.getPublicadoEn(), "publicado_en debe ser registrado");
        assertNull(persistido.getTokenLease(), "token_lease debe limpiarse tras el asentamiento");
        assertNull(persistido.getReservadoPor(), "reservado_por debe ser null");
        assertEquals(correlationId, persistido.getCorrelationId(), "correlation_id debe permanecer intacto");
        trackConsumption(DepositoEventoConsumer.CONSUMER_ID, evento.getIdEvento());
        awaitConsumption(DepositoEventoConsumer.CONSUMER_ID, evento.getIdEvento());
    }

    // ── 2. Mensaje No Enrutable y Publisher Returns ───────────────────────────
    @Test
    @DisplayName("02. Mensaje no enrutable activa Publisher Return (mandatory=true) y detecta falta de destino")
    void test02_mensajeNoEnrutableYPublisherReturn() throws Exception {
        CorrelationData correlationData = new CorrelationData(UUID.randomUUID().toString());

        // Publicar a clave no vinculada a ninguna cola
        rabbitTemplate.convertAndSend(
                JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS,
                "judicial.no.enrutable.test",
                "{\"test\":\"invalido\"}",
                correlationData
        );

        // Esperar retorno obligatorio
        ReturnedMessage returned = correlationData.getFuture()
                .thenApply(confirm -> correlationData.getReturned())
                .get(5, TimeUnit.SECONDS);

        assertNotNull(returned, "El mensaje no enrutable debió activar Basic.Return");
        assertEquals(312, returned.getReplyCode(), "Código NO_ROUTE esperado");
        assertEquals("NO_ROUTE", returned.getReplyText());
        assertEquals(JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS, returned.getExchange());
    }

    // ── 3. Recuperación tras Confirmación Perdida ─────────────────────────────
    @Test
    @DisplayName("03. Recuperación tras confirmación perdida: lease expira y Sweeper lo retorna a PENDIENTE")
    void test03_recuperacionConfirmacionPerdida() {
        UUID idEvento = UUID.randomUUID();
        UUID leasePerdido = UUID.randomUUID();

        // Evento que quedó EN_PROCESO por corte de red antes de recibir ACK
        OutboxEvent eventoZombie = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("DEPOSITO_REGISTRADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("2003")
                .payload("{\"monto\":3000}")
                .estadoPublicacion(EstadoPublicacion.EN_PROCESO)
                .tokenLease(leasePerdido)
                .reservadoPor("worker-caido")
                .bloqueadoHasta(Instant.now().minusSeconds(30)) // Expirado hace 30s
                .creadoEn(Instant.now().minusSeconds(120))
                .reintentos(0)
                .maxReintentos(5)
                .build();
        trackOutboxEvent(idEvento);
        outboxEventRepository.save(eventoZombie);

        // Sweeper recupera el evento
        int recuperados = sweeperService.barrerLeasesExpirados();
        assertEquals(1, recuperados, "El sweeper debe recuperar únicamente el lease propio de esta prueba");

        OutboxEvent persistido = outboxEventRepository.findById(idEvento).orElseThrow();
        assertEquals(EstadoPublicacion.PENDIENTE, persistido.getEstadoPublicacion());
        assertNull(persistido.getTokenLease(), "El lease expirado debe ser revocado");
        assertEquals(1, persistido.getReintentos(), "Reintentos debió incrementarse a 1");
    }

    // ── 4. Expiración de Lease y Sweeper ──────────────────────────────────────
    @Test
    @DisplayName("04. Expiración de lease durante publicación es detectada y reprogramada con Full Jitter")
    void test04_expiracionLeaseYSweeper() {
        UUID idEvento = UUID.randomUUID();
        OutboxEvent evento = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("DEPOSITO_VERSIONADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_version")
                .agregadoId("4001")
                .payload("{\"idVersion\":4001}")
                .estadoPublicacion(EstadoPublicacion.EN_PROCESO)
                .tokenLease(UUID.randomUUID())
                .reservadoPor("worker-lento")
                .bloqueadoHasta(Instant.now().minusSeconds(5))
                .creadoEn(Instant.now())
                .reintentos(1)
                .maxReintentos(5)
                .build();
        trackOutboxEvent(idEvento);
        outboxEventRepository.save(evento);

        int recuperados = sweeperService.barrerLeasesExpirados();
        assertEquals(1, recuperados, "El sweeper debe recuperar únicamente el lease propio de esta prueba");

        OutboxEvent actualizado = outboxEventRepository.findById(idEvento).orElseThrow();
        assertEquals(EstadoPublicacion.PENDIENTE, actualizado.getEstadoPublicacion());
        assertEquals(2, actualizado.getReintentos());
        assertNotNull(actualizado.getProximoIntentoEn());
        assertTrue(actualizado.getProximoIntentoEn().isAfter(Instant.now().minusSeconds(1)));
    }

    // ── 5. Rechazo de Worker Zombie ───────────────────────────────────────────
    @Test
    @DisplayName("05. Rechazo de Worker Zombie: confirmación tardía afecta 0 filas tras revocación de lease")
    void test05_rechazoWorkerZombie() {
        UUID idEvento = UUID.randomUUID();
        UUID tokenZombie = UUID.randomUUID();

        // 1. Worker zombie tenía el evento
        OutboxEvent evento = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("DEPOSITO_REGISTRADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("5001")
                .payload("{\"monto\":500}")
                .estadoPublicacion(EstadoPublicacion.EN_PROCESO)
                .tokenLease(tokenZombie)
                .reservadoPor("worker-zombie")
                .bloqueadoHasta(Instant.now().minusSeconds(10))
                .creadoEn(Instant.now())
                .reintentos(0)
                .maxReintentos(5)
                .build();
        trackOutboxEvent(idEvento);
        outboxEventRepository.save(evento);

        // 2. Sweeper revoca el lease
        assertEquals(1, sweeperService.barrerLeasesExpirados(),
                "El sweeper debe recuperar únicamente el lease zombie propio de esta prueba");

        // 3. Worker zombie despierta y trata de asentar con tokenZombie
        int filasAfectadas = transactionTemplate.execute(status ->
                outboxEventRepository.asentarPublicacionExitosa(idEvento, tokenZombie, Instant.now()));
        assertEquals(0, filasAfectadas, "El worker zombie no debe modificar ninguna fila");

        // El evento sigue en PENDIENTE o listo para nuevo worker
        OutboxEvent enBd = outboxEventRepository.findById(idEvento).orElseThrow();
        assertEquals(EstadoPublicacion.PENDIENTE, enBd.getEstadoPublicacion());
    }

    // ── 6. Estabilidad de correlationId y occurredAt ─────────────────────────
    @Test
    @DisplayName("06. Estabilidad de correlationId y occurredAt: permanecen idénticos a través de los reintentos")
    void test06_estabilidadCorrelationIdYOccurredAt() {
        UUID correlationIdFijo = UUID.randomUUID();
        Instant fechaCreacionFija = Instant.now().minusSeconds(600);

        OutboxEvent evento = OutboxEvent.builder()
                .idEvento(UUID.randomUUID())
                .tipoEvento("SOLICITUD_APROBADA")
                .correlationId(correlationIdFijo)
                .agregadoTipo("solicitud_cambio")
                .agregadoId("6001")
                .payload("{\"idSolicitud\":6001}")
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .proximoIntentoEn(Instant.now())
                .creadoEn(fechaCreacionFija)
                .reintentos(2)
                .maxReintentos(5)
                .build();
        trackOutboxEvent(evento.getIdEvento());
        OutboxEvent guardado = outboxEventRepository.save(evento);

        // Generar sobre en intento 1
        JudicialEventEnvelope envelope1 = JudicialEventEnvelope.fromOutboxEvent(guardado, objectMapper);
        assertEquals(correlationIdFijo, envelope1.getCorrelationId());
        assertEquals(fechaCreacionFija, envelope1.getOccurredAt());

        // Simular siguiente reintento en base de datos
        guardado.setReintentos(3);
        guardado.setProximoIntentoEn(Instant.now().plusSeconds(30));
        OutboxEvent actualizado = outboxEventRepository.save(guardado);

        // Generar sobre en intento 2
        JudicialEventEnvelope envelope2 = JudicialEventEnvelope.fromOutboxEvent(actualizado, objectMapper);
        assertEquals(envelope1.getCorrelationId(), envelope2.getCorrelationId(), "correlationId debe ser idéntico");
        assertEquals(envelope1.getOccurredAt(), envelope2.getOccurredAt(), "occurredAt debe ser idéntico");
        assertEquals(envelope1.getEventId(), envelope2.getEventId(), "eventId debe ser idéntico");
    }

    // ── 7. Full Jitter y Límite de 5 Reintentos ───────────────────────────────
    @Test
    @DisplayName("07. Full Jitter canónico: retardo acotado y límite estricto de 5 reintentos")
    void test07_fullJitterYLimiteReintentos() {
        UUID idEvento = UUID.randomUUID();
        UUID lease = UUID.randomUUID();

        OutboxEvent evento = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("DEPOSITO_REGISTRADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("7001")
                .payload("{\"monto\":7000}")
                .estadoPublicacion(EstadoPublicacion.EN_PROCESO)
                .tokenLease(lease)
                .reservadoPor("worker-7")
                .bloqueadoHasta(Instant.now().plusSeconds(60))
                .creadoEn(Instant.now())
                .reintentos(0)
                .maxReintentos(5)
                .build();
        trackOutboxEvent(idEvento);
        outboxEventRepository.save(evento);

        // Simular reintentos sucesivos 1, 2, 3, 4
        for (int intento = 1; intento <= 4; intento++) {
            Instant ahora = Instant.now();
            Instant proximo = jitterBackoff.calcularProximoIntento(intento, ahora);

            // Validar rango Full Jitter: [0, min(300, 5 * 2^intento)]
            long maxWaitSeconds = Math.min(300L, 5L * (1L << intento));
            assertTrue(proximo.toEpochMilli() <= ahora.toEpochMilli() + (maxWaitSeconds * 1000L) + 50L);

            final UUID currentLease = lease;
            int filas = transactionTemplate.execute(status ->
                    outboxEventRepository.registrarReintentoFallido(idEvento, currentLease, proximo, "Error de prueba"));
            assertEquals(1, filas);

            // Volver a simular reserva para el siguiente ciclo
            evento = outboxEventRepository.findById(idEvento).orElseThrow();
            lease = UUID.randomUUID();
            evento.setEstadoPublicacion(EstadoPublicacion.EN_PROCESO);
            evento.setTokenLease(lease);
            evento.setReservadoPor("worker-7");
            evento.setBloqueadoHasta(Instant.now().plusSeconds(60));
            evento.setProximoIntentoEn(null);
            outboxEventRepository.save(evento);
        }

        OutboxEvent persistido = outboxEventRepository.findById(idEvento).orElseThrow();
        assertEquals(4, persistido.getReintentos(), "Deben haberse registrado exactamente 4 fallos previos");
    }

    // ── 8. Transición a FALLIDO ───────────────────────────────────────────────
    @Test
    @DisplayName("08. Transición a estado terminal FALLIDO al alcanzar el 5to fallo confirmado")
    void test08_transicionAFallido() {
        UUID idEvento = UUID.randomUUID();
        UUID lease = UUID.randomUUID();

        OutboxEvent evento = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("DEPOSITO_REGISTRADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("8001")
                .payload("{\"monto\":8000}")
                .estadoPublicacion(EstadoPublicacion.EN_PROCESO)
                .tokenLease(lease)
                .reservadoPor("worker-8")
                .bloqueadoHasta(Instant.now().plusSeconds(60))
                .creadoEn(Instant.now())
                .reintentos(4) // 4 fallos previos, el 5to alcanza el techo
                .maxReintentos(5)
                .build();
        trackOutboxEvent(idEvento);
        outboxEventRepository.save(evento);

        int filas = transactionTemplate.execute(status ->
                outboxEventRepository.registrarFalloTerminal(
                        idEvento,
                        lease,
                        "Límite máximo de 5 reintentos alcanzado en broker RabbitMQ"
                ));
        assertEquals(1, filas);

        OutboxEvent fallido = outboxEventRepository.findById(idEvento).orElseThrow();
        assertEquals(EstadoPublicacion.FALLIDO, fallido.getEstadoPublicacion());
        assertEquals(5, fallido.getReintentos());
        assertNull(fallido.getTokenLease());
        assertNull(fallido.getProximoIntentoEn());
        assertTrue(fallido.getUltimoError().contains("5 reintentos"));
    }

    // ── 9. Error Permanente en Consumidor y Envío a DLQ ───────────────────────
    @Test
    @DisplayName("09. Error permanente en consumidor: versión incompatible es enviada inmediatamente a la DLQ")
    void test09_errorPermanenteYEnvioADlq() throws Exception {
        UUID idEvento = UUID.randomUUID();
        // Sobre con versión corrupta o incompatible
        JudicialEventEnvelope envelopeInvalido = new JudicialEventEnvelope(
                idEvento,
                "DEPOSITO_REGISTRADO",
                "99.0-INCOMPATIBLE",
                Instant.now(),
                "deposito_judicial",
                "9001",
                1L,
                UUID.randomUUID(),
                objectMapper.readTree("{\"monto\":9000}")
        );

        // Publicar directamente a la cola de depósitos
        rabbitTemplate.convertAndSend(
                JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS,
                JudicialEventRouting.ROUTING_KEY_DEPOSITO_REGISTRADO,
                envelopeInvalido
        );

        // Verificar que el mensaje llegó a la DLQ
        Message dlqMsg = rabbitTemplate.receive(JudicialEventRouting.DLQ_DEPOSITOS, 3000);
        assertNotNull(dlqMsg, "El mensaje con error permanente debió ser enrutado a la DLQ");
        String body = new String(dlqMsg.getBody());
        assertTrue(body.contains(idEvento.toString()));
        assertTrue(body.contains("99.0-INCOMPATIBLE"));
    }

    // ── 10. Error Transitorio en Consumidor y Reintentos Locales ───────────────
    @Test
    @DisplayName("10. Error transitorio en consumidor: revierte la transacción local y permite reintentos exitosos")
    void test10_errorTransitorioReintentosLocales() {
        UUID idEvento = UUID.randomUUID();
        JudicialEventEnvelope envelope = new JudicialEventEnvelope(
                idEvento,
                "DEPOSITO_REGISTRADO",
                "1.0",
                Instant.now(),
                "deposito_judicial",
                "10001",
                1L,
                UUID.randomUUID(),
                objectMapper.createObjectNode()
        );

        String consumidorId = "consumidor-test-transitorio";
        trackConsumption(consumidorId, idEvento);

        // Simular que el primer intento arroja fallo transitorio (debe hacer rollback)
        assertThrows(RuntimeException.class, () -> {
            idempotentConsumerService.procesarEventoTransaccional(
                    envelope,
                    consumidorId,
                    () -> {
                        throw new RuntimeException("Fallo transitorio simulado de red");
                    }
            );
        });

        // Verificar que debido al rollback transaccional, el registro NO quedó en mensaje_consumido
        assertFalse(mensajeConsumidoRepository.existsById_ConsumidorIdAndId_IdEvento(consumidorId, idEvento),
                "El registro de deduplicación debió revertirse por el rollback");

        // Simular que el reintento subsiguiente tiene éxito
        AtomicInteger efectoEjecutado = new AtomicInteger(0);
        boolean procesado = idempotentConsumerService.procesarEventoTransaccional(
                envelope,
                consumidorId,
                efectoEjecutado::incrementAndGet
        );

        assertTrue(procesado, "El reintento debió procesarse exitosamente tras resolver el fallo transitorio");
        assertEquals(1, efectoEjecutado.get(), "El efecto debió ejecutarse exactamente una vez");
        assertTrue(mensajeConsumidoRepository.existsById_ConsumidorIdAndId_IdEvento(consumidorId, idEvento),
                "El registro de deduplicación debe quedar asentado tras el reintento exitoso");
    }

    // ── 11. Caída Física entre Commit y ACK (Redelivery con Broker Real) ───────────
    @Test
    @DisplayName("11. Caída física entre commit y ACK: broker real redespacha con redelivered=true y deduplica sin efecto secundario")
    void test11_caidaFisicaEntreCommitYRedelivery() throws Exception {
        String testQueueName = REDELIVERY_QUEUE;
        Queue testQueue = new Queue(testQueueName, true, false, false);
        rabbitAdmin.declareQueue(testQueue);

        UUID idEvento = UUID.randomUUID();
        String consumidorId = "consumidor-redelivery-fisico-" + UUID.randomUUID();
        trackConsumption(consumidorId, idEvento);
        JudicialEventEnvelope envelope = new JudicialEventEnvelope(
                idEvento,
                "DEPOSITO_REGISTRADO",
                "1.0",
                Instant.now(),
                "deposito_judicial",
                "11001",
                1L,
                UUID.randomUUID(),
                objectMapper.readTree("{\"monto\":11000}")
        );

        // 1. Publicar mensaje real al broker RabbitMQ directamente en la cola de prueba
        byte[] body = objectMapper.writeValueAsBytes(envelope);
        rabbitTemplate.send("", testQueueName, new Message(body, new MessageProperties()));

        AtomicInteger ejecucionesEfecto = new AtomicInteger(0);
        com.rabbitmq.client.Connection nativeConn1 = null;
        Channel nativeCh1 = null;
        com.rabbitmq.client.Connection nativeConn2 = null;
        Channel nativeCh2 = null;
        try {
            // 2. Primera entrega sin ACK mediante conexión física nativa.
            org.springframework.amqp.rabbit.connection.CachingConnectionFactory ccf =
                    (org.springframework.amqp.rabbit.connection.CachingConnectionFactory) rabbitTemplate.getConnectionFactory();
            nativeConn1 = ccf.getRabbitConnectionFactory().newConnection();
            nativeCh1 = nativeConn1.createChannel();

            GetResponse resp1 = nativeCh1.basicGet(testQueueName, false);
            assertNotNull(resp1, "El mensaje debe estar disponible en RabbitMQ para la primera entrega");
            assertFalse(resp1.getEnvelope().isRedeliver(), "La primera entrega NO debe tener la bandera redelivered");

            JudicialEventEnvelope recibido1 = objectMapper.readValue(resp1.getBody(), JudicialEventEnvelope.class);
            assertEquals(idEvento, recibido1.getEventId());

            // 3. Commit del efecto de negocio en PostgreSQL, antes de emitir ACK.
            boolean procesado1 = idempotentConsumerService.procesarEventoTransaccional(
                    recibido1,
                    consumidorId,
                    ejecucionesEfecto::incrementAndGet
            );
            assertTrue(procesado1, "El primer procesamiento debió completar y confirmar en PostgreSQL");
            assertEquals(1, ejecucionesEfecto.get(), "El efecto de negocio debe ejecutarse exactamente una vez");
            assertTrue(mensajeConsumidoRepository.existsById_ConsumidorIdAndId_IdEvento(consumidorId, idEvento),
                    "El evento debe quedar registrado en mensaje_consumido");

            // Cierre abrupto de la conexión sin ACK: RabbitMQ debe reencolar la entrega pendiente.
            nativeConn1.abort();
            nativeConn1 = null;
            nativeCh1 = null;

            nativeConn2 = ccf.getRabbitConnectionFactory().newConnection();
            nativeCh2 = nativeConn2.createChannel();
            GetResponse resp2 = null;
            for (int i = 0; i < 30; i++) {
                resp2 = nativeCh2.basicGet(testQueueName, false);
                if (resp2 != null) {
                    break;
                }
                Thread.sleep(100);
            }
            assertNotNull(resp2, "RabbitMQ debió reentregar físicamente el mensaje no confirmado");
            assertTrue(resp2.getEnvelope().isRedeliver(),
                    "RabbitMQ debe establecer redelivered=true después de perder la conexión sin ACK");

            JudicialEventEnvelope recibido2 = objectMapper.readValue(resp2.getBody(), JudicialEventEnvelope.class);
            assertEquals(idEvento, recibido2.getEventId());

            boolean procesado2 = idempotentConsumerService.procesarEventoTransaccional(
                    recibido2,
                    consumidorId,
                    ejecucionesEfecto::incrementAndGet
            );
            assertFalse(procesado2, "La reentrega debe detectarse como duplicada en PostgreSQL");
            assertEquals(1, ejecucionesEfecto.get(), "La reentrega no debe repetir el efecto secundario");

            nativeCh2.basicAck(resp2.getEnvelope().getDeliveryTag(), false);
            assertNull(nativeCh2.basicGet(testQueueName, true), "La cola propia debe quedar vacía tras el ACK");
        } finally {
            closeQuietly(nativeCh1);
            abortQuietly(nativeConn1);
            closeQuietly(nativeCh2);
            closeQuietly(nativeConn2);
            rabbitAdmin.deleteQueue(testQueueName);
        }
    }

    private static void closeQuietly(Channel channel) {
        if (channel != null) {
            try {
                channel.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static void closeQuietly(com.rabbitmq.client.Connection connection) {
        if (connection != null) {
            try {
                connection.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static void abortQuietly(com.rabbitmq.client.Connection connection) {
        if (connection != null) {
            try {
                connection.abort();
            } catch (Exception ignored) {
            }
        }
    }

    // ── 12. Un Solo Efecto de Negocio Ante Duplicados ─────────────────────────
    @Test
    @DisplayName("12. Idempotencia estricta: múltiples entregas del mismo idEvento ejecutan exactamente una vez el efecto")
    void test12_unSoloEfectoDeNegocioAnteDuplicados() {
        UUID idEvento = UUID.randomUUID();
        JudicialEventEnvelope envelope = new JudicialEventEnvelope(
                idEvento,
                "SOLICITUD_APROBADA",
                "1.0",
                Instant.now(),
                "solicitud_cambio",
                "12001",
                1L,
                UUID.randomUUID(),
                objectMapper.createObjectNode()
        );

        AtomicInteger contador = new AtomicInteger(0);
        String consumidorId = "consumidor-idempotencia-12";
        trackConsumption(consumidorId, idEvento);

        // Enviar 5 veces consecutivas el mismo evento
        for (int i = 0; i < 5; i++) {
            idempotentConsumerService.procesarEventoTransaccional(
                    envelope,
                    consumidorId,
                    contador::incrementAndGet
            );
        }

        assertEquals(1, contador.get(), "El efecto debe ejecutarse exactamente una vez para el mismo consumidor");
    }

    // ── 13. Segregación de Rutas de Depósitos y Solicitudes ───────────────────
    @Test
    @DisplayName("13. Segregación de rutas: eventos de depósito van solo a cola depósito y solicitudes solo a solicitudes")
    void test13_segregacionRutasDepositosYSolicitudes() throws Exception {
        UUID idDeposito = UUID.randomUUID();
        UUID idSolicitud = UUID.randomUUID();
        trackConsumption(DepositoEventoConsumer.CONSUMER_ID, idDeposito);
        trackConsumption(SolicitudEventoConsumer.CONSUMER_ID, idSolicitud);

        // 1. Publicar evento de depósito
        JudicialEventEnvelope envDeposito = new JudicialEventEnvelope(
                idDeposito,
                "DEPOSITO_REGISTRADO",
                "1.0",
                Instant.now(),
                "deposito_judicial",
                "13001",
                1L,
                UUID.randomUUID(),
                objectMapper.createObjectNode()
        );
        rabbitTemplate.convertAndSend(
                JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS,
                JudicialEventRouting.ROUTING_KEY_DEPOSITO_REGISTRADO,
                envDeposito
        );

        // 2. Publicar evento de solicitud
        JudicialEventEnvelope envSolicitud = new JudicialEventEnvelope(
                idSolicitud,
                "SOLICITUD_APROBADA",
                "1.0",
                Instant.now(),
                "solicitud_cambio",
                "13002",
                1L,
                UUID.randomUUID(),
                objectMapper.createObjectNode()
        );
        rabbitTemplate.convertAndSend(
                JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS,
                JudicialEventRouting.ROUTING_KEY_SOLICITUD_APROBADA,
                envSolicitud
        );

        awaitConsumption(DepositoEventoConsumer.CONSUMER_ID, idDeposito);
        awaitConsumption(SolicitudEventoConsumer.CONSUMER_ID, idSolicitud);
        assertFalse(mensajeConsumidoRepository.existsById_ConsumidorIdAndId_IdEvento(
                        SolicitudEventoConsumer.CONSUMER_ID, idDeposito),
                "El evento de depósito no debe llegar al consumidor de solicitudes");
        assertFalse(mensajeConsumidoRepository.existsById_ConsumidorIdAndId_IdEvento(
                        DepositoEventoConsumer.CONSUMER_ID, idSolicitud),
                "El evento de solicitud no debe llegar al consumidor de depósitos");
    }

    // ── 14. Reprocesamiento Administrativo de DLQ Sin Ciclos ──────────────────
    @Test
    @DisplayName("14. Reprocesamiento administrativo desde DLQ sin ciclos: redespacho preserva identificadores")
    void test14_reprocesamientoDlqSinCiclos() throws Exception {
        UUID idEvento = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        trackConsumption(DepositoEventoConsumer.CONSUMER_ID, idEvento);

        // Mensaje colocado directamente en la DLQ de depósitos
        JudicialEventEnvelope envelope = new JudicialEventEnvelope(
                idEvento,
                "DEPOSITO_REGISTRADO",
                "1.0",
                Instant.now(),
                "deposito_judicial",
                "14001",
                1L,
                correlationId,
                objectMapper.readTree("{\"monto\":1400}")
        );
        rabbitTemplate.convertAndSend(
                JudicialEventRouting.DLX_DEPOSITOS,
                JudicialEventRouting.ROUTING_KEY_DEPOSITOS_DLQ,
                envelope
        );

        // 1. Extraer de la DLQ (simulación de herramienta administrativa)
        Message mensajeDlq = rabbitTemplate.receive(JudicialEventRouting.DLQ_DEPOSITOS, 3000);
        assertNotNull(mensajeDlq, "Debe existir mensaje en la DLQ");

        JudicialEventEnvelope recibidoDlq = objectMapper.readValue(mensajeDlq.getBody(), JudicialEventEnvelope.class);
        assertEquals(idEvento, recibidoDlq.getEventId());
        assertEquals(correlationId, recibidoDlq.getCorrelationId());

        // 2. Redespachar hacia el exchange principal con la routing key canónica
        rabbitTemplate.convertAndSend(
                JudicialEventRouting.EXCHANGE_JUDICIAL_EVENTS,
                JudicialEventRouting.ROUTING_KEY_DEPOSITO_REGISTRADO,
                recibidoDlq
        );

        awaitConsumption(DepositoEventoConsumer.CONSUMER_ID, idEvento);
    }

    // ── 15. Observabilidad y Métricas Micrometer ──────────────────────────────
    @Test
    @DisplayName("15. Observabilidad: contadores, gauges y duración se registran con cardinalidad acotada")
    void test15_observabilidadYMetricas() {
        long pendingBefore = outboxEventRepository.countByEstadoPublicacion(EstadoPublicacion.PENDIENTE);
        double publishedBefore = meterRegistry.get("judicial.outbox.events.published.total").counter().count();
        double retryingBefore = meterRegistry.get("judicial.outbox.events.retrying.total").counter().count();
        double failedBefore = meterRegistry.get("judicial.outbox.events.failed.total").counter().count();
        double leaseConflictsBefore = meterRegistry.get("judicial.outbox.lease.conflicts.total").counter().count();
        long durationCountBefore = meterRegistry.get("judicial.outbox.events.duration").timer().count();
        UUID eventId = UUID.randomUUID();
        trackOutboxEvent(eventId);
        OutboxEvent pendingEvent = OutboxEvent.builder()
                .idEvento(eventId)
                .tipoEvento("DEPOSITO_REGISTRADO")
                .correlationId(UUID.randomUUID())
                .agregadoTipo("deposito_judicial")
                .agregadoId("15001")
                .payload("{\"idDeposito\":15001}")
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .proximoIntentoEn(Instant.now())
                .creadoEn(Instant.now())
                .reintentos(0)
                .maxReintentos(5)
                .build();
        outboxEventRepository.saveAndFlush(pendingEvent);

        outboxMetrics.incrementPublished();
        outboxMetrics.incrementRetrying();
        outboxMetrics.incrementFailed();
        outboxMetrics.incrementLeaseConflicts();
        outboxMetrics.recordDuration(125);

        assertEquals(publishedBefore + 1,
                meterRegistry.get("judicial.outbox.events.published.total").counter().count());
        assertEquals(retryingBefore + 1,
                meterRegistry.get("judicial.outbox.events.retrying.total").counter().count());
        assertEquals(failedBefore + 1,
                meterRegistry.get("judicial.outbox.events.failed.total").counter().count());
        assertEquals(leaseConflictsBefore + 1,
                meterRegistry.get("judicial.outbox.lease.conflicts.total").counter().count());
        assertEquals(durationCountBefore + 1,
                meterRegistry.get("judicial.outbox.events.duration").timer().count());

        double pendingGauge = meterRegistry.get("judicial.outbox.events.pending").gauge().value();
        assertEquals(pendingBefore + 1, (long) pendingGauge,
                "El gauge de pendientes debe reflejar el registro real propio en PostgreSQL");
        assertDoesNotThrow(() -> outboxMetrics.incrementPublished());
        assertEquals(publishedBefore + 2,
                meterRegistry.get("judicial.outbox.events.published.total").counter().count());
    }
}
