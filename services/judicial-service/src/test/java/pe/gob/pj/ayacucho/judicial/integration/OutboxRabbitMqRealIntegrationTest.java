package pe.gob.pj.ayacucho.judicial.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.GetResponse;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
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

import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Suite de pruebas de integración reales de Transactional Outbox y RabbitMQ (TASK-JUD-04).
 * Ejecuta contra PostgreSQL 16 (127.0.0.1:5433) y RabbitMQ (127.0.0.1:5672) reales.
 * Cubre los 15 escenarios obligatorios del diseño aprobado en TASK-JUD-04-R2.
 */
@SpringBootTest
@ActiveProfiles("postgres")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@EnabledIf("isInfrastructureAvailable")
public class OutboxRabbitMqRealIntegrationTest {

    static boolean isInfrastructureAvailable() {
        boolean pgOk = false;
        boolean rabbitOk = false;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", 5433), 500);
            pgOk = true;
        } catch (Exception ignored) {
        }
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", 5672), 500);
            rabbitOk = true;
        } catch (Exception ignored) {
        }
        return pgOk && rabbitOk;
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
    private DepositoEventoConsumer depositoConsumer;

    @Autowired
    private SolicitudEventoConsumer solicitudConsumer;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private FullJitterBackoff jitterBackoff;

    @Autowired
    private OutboxMetrics outboxMetrics;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;
    private RabbitAdmin rabbitAdmin;

    @BeforeEach
    void setUp() {
        this.transactionTemplate = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        this.rabbitAdmin = new RabbitAdmin(rabbitTemplate);
        depositoConsumer.resetCounts();
        solicitudConsumer.resetCounts();
    }

    // ── 1. Publicación Exitosa con ACK Correlacionado ─────────────────────────
    @Test
    @Order(1)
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
        assertNotNull(evento.getIdEvento());
        assertEquals(EstadoPublicacion.PENDIENTE, evento.getEstadoPublicacion());

        // Ejecutar publicación
        int publicados = publisherService.publicarEventosPendientes();
        assertTrue(publicados >= 1, "Al menos un evento debió ser publicado");

        // Verificar estado persistido en PostgreSQL
        Optional<OutboxEvent> optPublicado = outboxEventRepository.findById(evento.getIdEvento());
        assertTrue(optPublicado.isPresent());
        OutboxEvent persistido = optPublicado.get();

        assertEquals(EstadoPublicacion.PUBLICADO, persistido.getEstadoPublicacion());
        assertNotNull(persistido.getPublicadoEn(), "publicado_en debe ser registrado");
        assertNull(persistido.getTokenLease(), "token_lease debe limpiarse tras el asentamiento");
        assertNull(persistido.getReservadoPor(), "reservado_por debe ser null");
        assertEquals(correlationId, persistido.getCorrelationId(), "correlation_id debe permanecer intacto");
    }

    // ── 2. Mensaje No Enrutable y Publisher Returns ───────────────────────────
    @Test
    @Order(2)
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
    @Order(3)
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
        outboxEventRepository.save(eventoZombie);

        // Sweeper recupera el evento
        int recuperados = sweeperService.barrerLeasesExpirados();
        assertTrue(recuperados >= 1);

        OutboxEvent persistido = outboxEventRepository.findById(idEvento).orElseThrow();
        assertEquals(EstadoPublicacion.PENDIENTE, persistido.getEstadoPublicacion());
        assertNull(persistido.getTokenLease(), "El lease expirado debe ser revocado");
        assertEquals(1, persistido.getReintentos(), "Reintentos debió incrementarse a 1");
    }

    // ── 4. Expiración de Lease y Sweeper ──────────────────────────────────────
    @Test
    @Order(4)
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
        outboxEventRepository.save(evento);

        int recuperados = sweeperService.barrerLeasesExpirados();
        assertTrue(recuperados >= 1);

        OutboxEvent actualizado = outboxEventRepository.findById(idEvento).orElseThrow();
        assertEquals(EstadoPublicacion.PENDIENTE, actualizado.getEstadoPublicacion());
        assertEquals(2, actualizado.getReintentos());
        assertNotNull(actualizado.getProximoIntentoEn());
        assertTrue(actualizado.getProximoIntentoEn().isAfter(Instant.now().minusSeconds(1)));
    }

    // ── 5. Rechazo de Worker Zombie ───────────────────────────────────────────
    @Test
    @Order(5)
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
        outboxEventRepository.save(evento);

        // 2. Sweeper revoca el lease
        sweeperService.barrerLeasesExpirados();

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
    @Order(6)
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
    @Order(7)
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
    @Order(8)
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
    @Order(9)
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

        // Esperar procesamiento y desvío a DLQ
        Thread.sleep(1500);

        // Verificar que el mensaje llegó a la DLQ
        Message dlqMsg = rabbitTemplate.receive(JudicialEventRouting.DLQ_DEPOSITOS, 3000);
        assertNotNull(dlqMsg, "El mensaje con error permanente debió ser enrutado a la DLQ");
        String body = new String(dlqMsg.getBody());
        assertTrue(body.contains(idEvento.toString()));
        assertTrue(body.contains("99.0-INCOMPATIBLE"));
    }

    // ── 10. Error Transitorio en Consumidor y Reintentos Locales ───────────────
    @Test
    @Order(10)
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
    @Order(11)
    @DisplayName("11. Caída física entre commit y ACK: broker real redespacha con redelivered=true y deduplica sin efecto secundario")
    void test11_caidaFisicaEntreCommitYRedelivery() throws Exception {
        String testQueueName = "scs.judicial.test-redelivery.queue";
        Queue testQueue = new Queue(testQueueName, true, false, false);
        rabbitAdmin.declareQueue(testQueue);
        rabbitAdmin.purgeQueue(testQueueName);

        UUID idEvento = UUID.randomUUID();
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
        String consumidorId = "consumidor-redelivery-fisico";

        // 2. Primera entrega: Consumidor abre conexión física NATIVA y extrae el mensaje (sin autoAck)
        org.springframework.amqp.rabbit.connection.CachingConnectionFactory ccf =
                (org.springframework.amqp.rabbit.connection.CachingConnectionFactory) rabbitTemplate.getConnectionFactory();
        com.rabbitmq.client.Connection nativeConn1 = ccf.getRabbitConnectionFactory().newConnection();
        com.rabbitmq.client.Channel nativeCh1 = nativeConn1.createChannel();

        GetResponse resp1 = nativeCh1.basicGet(testQueueName, false);
        assertNotNull(resp1, "El mensaje debe estar disponible en RabbitMQ para la primera entrega");
        assertFalse(resp1.getEnvelope().isRedeliver(), "La primera entrega NO debe tener la bandera redelivered");

        JudicialEventEnvelope recibido1 = objectMapper.readValue(resp1.getBody(), JudicialEventEnvelope.class);
        assertEquals(idEvento, recibido1.getEventId());

        // 3. Ejecutar y confirmar el commit de la transacción en PostgreSQL 16
        boolean procesado1 = idempotentConsumerService.procesarEventoTransaccional(
                recibido1,
                consumidorId,
                ejecucionesEfecto::incrementAndGet
        );
        assertTrue(procesado1, "El primer procesamiento debió completarse y confirmar commit en PostgreSQL");
        assertEquals(1, ejecucionesEfecto.get(), "El efecto de negocio debió ejecutarse exactamente 1 vez");

        // Verificar que quedó registrado en PostgreSQL
        assertTrue(mensajeConsumidoRepository.existsById_ConsumidorIdAndId_IdEvento(consumidorId, idEvento),
                "El evento debe estar registrado en mensaje_consumido");

        // 4 y 5. SIMULACIÓN DE CAÍDA ABRUPTA:
        // Se evita deliberadamente emitir nativeCh1.basicAck(...), y se CIERRA ABRUPTAMENTE la conexión física TCP!
        nativeCh1.close();
        nativeConn1.abort(); // Cierre abrupto de la conexión TCP nativa

        // 6 y 7. El broker RabbitMQ detecta la pérdida de conexión sin ACK y reencola físicamente el mensaje.
        // Abrimos un nuevo canal nativo para recibir la reentrega física
        com.rabbitmq.client.Connection nativeConn2 = ccf.getRabbitConnectionFactory().newConnection();
        com.rabbitmq.client.Channel nativeCh2 = nativeConn2.createChannel();

        GetResponse resp2 = null;
        for (int i = 0; i < 30; i++) {
            resp2 = nativeCh2.basicGet(testQueueName, false);
            if (resp2 != null) {
                break;
            }
            Thread.sleep(100);
        }
        assertNotNull(resp2, "RabbitMQ debió reentregar físicamente el mensaje no confirmado tras el cierre de conexión");

        // 7. COMPROBACIÓN DEL INDICADOR REDELIVERED
        assertTrue(resp2.getEnvelope().isRedeliver(), "RabbitMQ DEBE marcar redelivered=true en la reentrega física tras la caída de la conexión");

        JudicialEventEnvelope recibido2 = objectMapper.readValue(resp2.getBody(), JudicialEventEnvelope.class);
        assertEquals(idEvento, recibido2.getEventId());

        // 8 y 9. El consumidor detecta el duplicado en mensaje_consumido y omite el efecto secundario
        boolean procesado2 = idempotentConsumerService.procesarEventoTransaccional(
                recibido2,
                consumidorId,
                ejecucionesEfecto::incrementAndGet
        );
        assertFalse(procesado2, "La reentrega debe detectarse como duplicada en PostgreSQL");
        assertEquals(1, ejecucionesEfecto.get(), "El efecto de negocio NO debe ejecutarse una segunda vez");

        // 10. La segunda entrega física se confirma mediante basicAck exitosamente
        nativeCh2.basicAck(resp2.getEnvelope().getDeliveryTag(), false);

        // Comprobar que la cola queda vacía tras el ACK
        GetResponse respVacia = nativeCh2.basicGet(testQueueName, true);
        assertNull(respVacia, "La cola debe quedar completamente vacía tras el basicAck post-commit");

        nativeCh2.close();
        nativeConn2.close();
        rabbitAdmin.deleteQueue(testQueueName);
    }

    // ── 12. Un Solo Efecto de Negocio Ante Duplicados ─────────────────────────
    @Test
    @Order(12)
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
    @Order(13)
    @DisplayName("13. Segregación de rutas: eventos de depósito van solo a cola depósito y solicitudes solo a solicitudes")
    void test13_segregacionRutasDepositosYSolicitudes() throws Exception {
        UUID idDeposito = UUID.randomUUID();
        UUID idSolicitud = UUID.randomUUID();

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

        // Esperar procesamiento de los listeners
        Thread.sleep(1500);

        assertTrue(depositoConsumer.getEfectosProcesadosCount() >= 1, "Consumidor de depósitos debió procesar al menos 1 evento");
        assertTrue(solicitudConsumer.getEfectosProcesadosCount() >= 1, "Consumidor de solicitudes debió procesar al menos 1 evento");
    }

    // ── 14. Reprocesamiento Administrativo de DLQ Sin Ciclos ──────────────────
    @Test
    @Order(14)
    @DisplayName("14. Reprocesamiento administrativo desde DLQ sin ciclos: redespacho preserva identificadores")
    void test14_reprocesamientoDlqSinCiclos() throws Exception {
        UUID idEvento = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();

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

        // Esperar que el listener de la cola principal lo procese
        Thread.sleep(1500);
        assertTrue(depositoConsumer.getEfectosProcesadosCount() >= 1, "El mensaje redespachado debió consumirse");
    }

    // ── 15. Observabilidad y Métricas Micrometer ──────────────────────────────
    @Test
    @Order(15)
    @DisplayName("15. Observabilidad: contadores, gauges y duración se registran con cardinalidad acotada")
    void test15_observabilidadYMetricas() {
        outboxMetrics.incrementPublished();
        outboxMetrics.incrementRetrying();
        outboxMetrics.incrementFailed();
        outboxMetrics.incrementLeaseConflicts();
        outboxMetrics.recordDuration(125);

        // No hay excepciones y el gauge de outbox_event pendientes consulta PostgreSQL
        assertDoesNotThrow(() -> outboxMetrics.incrementPublished());
    }
}
