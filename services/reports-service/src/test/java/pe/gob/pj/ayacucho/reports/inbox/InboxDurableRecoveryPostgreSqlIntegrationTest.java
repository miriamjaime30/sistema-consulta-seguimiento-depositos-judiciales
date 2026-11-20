package pe.gob.pj.ayacucho.reports.inbox;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import pe.gob.pj.ayacucho.reports.AbstractPostgreSqlIntegrationTest;
import pe.gob.pj.ayacucho.reports.config.JacksonConfig;
import pe.gob.pj.ayacucho.reports.infrastructure.backoff.FullJitterBackoff;
import pe.gob.pj.ayacucho.reports.infrastructure.canonical.CanonicalizationResult;
import pe.gob.pj.ayacucho.reports.infrastructure.canonical.Rfc8785Canonicalizer;
import pe.gob.pj.ayacucho.reports.persistence.dlq.DlqClaimRecord;
import pe.gob.pj.ayacucho.reports.persistence.dlq.DlqOutboxRepository;
import pe.gob.pj.ayacucho.reports.persistence.fencing.LeaseAcquisitionResult;
import pe.gob.pj.ayacucho.reports.persistence.fencing.LeaseFencingRepository;
import pe.gob.pj.ayacucho.reports.persistence.inbox.InboxClaimRecord;
import pe.gob.pj.ayacucho.reports.persistence.inbox.InboxDurableRepository;
import pe.gob.pj.ayacucho.reports.persistence.inbox.OrphanReceptionRecord;
import pe.gob.pj.ayacucho.reports.persistence.inbox.TransientFailureResult;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pruebas de integración para TASK-JUD-06-E-03-IMPLEMENT-01.
 * Cubre los 20 puntos obligatorios de verificación en PostgreSQL 16 real (Testcontainers).
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas de Integración de Recuperación Durable de Inbox, Full Jitter y DLQ (PostgreSQL 16)")
class InboxDurableRecoveryPostgreSqlIntegrationTest extends AbstractPostgreSqlIntegrationTest {

    private DriverManagerDataSource createDataSourceAsApp() {
        return new DriverManagerDataSource(postgres.getJdbcUrl(), "reports_app", "app_pass");
    }

    private DriverManagerDataSource createDataSourceAsMigrator() {
        return new DriverManagerDataSource(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
    }

    private InboxDurableRepository createInboxRepo() {
        return new InboxDurableRepository(new JdbcTemplate(createDataSourceAsApp()));
    }

    private DlqOutboxRepository createDlqRepo() {
        return new DlqOutboxRepository(new JdbcTemplate(createDataSourceAsApp()));
    }

    private LeaseFencingRepository createFencingRepo() {
        return new LeaseFencingRepository(new JdbcTemplate(createDataSourceAsApp()));
    }

    @Test
    @Order(1)
    @DisplayName("1. Recepción durable antes de procesamiento: persiste en inbox_recepcion_amqp con metadatos V6")
    void test01_recepcionDurableAntesDeProcesamiento() throws Exception {
        InboxDurableRepository repo = createInboxRepo();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        byte[] payloadBytes = "{\"test\":\"recepcion_durable\"}".getBytes(StandardCharsets.UTF_8);
        String sha256 = "1111111111111111111111111111111111111111111111111111111111111111";

        long idRecepcion = repo.registrarRecepcionV6(
                now,
                eventId,
                payloadBytes,
                sha256,
                "{\"envelope\":\"data\"}",
                payloadBytes,
                sha256,
                true,
                "scs.judicial.expediente-eventos",
                "msg-uuid-001"
        );

        assertThat(idRecepcion).isPositive();

        // Verificar persistencia física con migrator
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT estado_recepcion, routing_key, message_id, raw_message_bytes FROM reports.inbox_recepcion_amqp WHERE id_recepcion = ?")) {
            ps.setLong(1, idRecepcion);
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString("estado_recepcion")).isEqualTo("RECIBIDO");
            assertThat(rs.getString("routing_key")).isEqualTo("scs.judicial.expediente-eventos");
            assertThat(rs.getString("message_id")).isEqualTo("msg-uuid-001");
            assertThat(rs.getBytes("raw_message_bytes")).isEqualTo(payloadBytes);
        }
    }

    @Test
    @Order(2)
    @DisplayName("2. Recepción recuperable sin deduplicación (huérfana): identificable por fn_reclamar_recepciones_huerfanas")
    void test02_recepcionRecuperableSinDeduplicacion() throws Exception {
        InboxDurableRepository repo = createInboxRepo();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime pastTime = OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(60);
        byte[] rawBytes = "{\"orphan\":\"true\"}".getBytes(StandardCharsets.UTF_8);
        String sha256 = "2222222222222222222222222222222222222222222222222222222222222222";

        // Insertar directamente como migrator una recepción huérfana de hace 60s
        long idOrphan;
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO reports.inbox_recepcion_amqp " +
                             "(received_at, event_id_declarado, raw_message_bytes, raw_payload_sha256, estado_recepcion, routing_key) " +
                             "VALUES (?, ?, ?, ?, 'RECIBIDO', 'scs.judicial.test') RETURNING id_recepcion")) {
            ps.setObject(1, pastTime);
            ps.setObject(2, eventId);
            ps.setBytes(3, rawBytes);
            ps.setString(4, sha256);
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            idOrphan = rs.getLong("id_recepcion");
        }

        // Reclamar con reports_app pidiendo recepciones con antigüedad > 30s
        List<OrphanReceptionRecord> orphans = repo.reclamarRecepcionesHuerfanas(10, 30);
        assertThat(orphans).isNotEmpty();
        boolean found = orphans.stream().anyMatch(o -> o.idRecepcion() == idOrphan);
        assertThat(found).isTrue();

        // En BD el estado debe haber cambiado a EN_PROCESO
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT estado_recepcion FROM reports.inbox_recepcion_amqp WHERE id_recepcion = ?")) {
            ps.setLong(1, idOrphan);
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString("estado_recepcion")).isEqualTo("EN_PROCESO");
        }
    }

    @Test
    @Order(3)
    @DisplayName("3. Mensaje inválido sin eventId: persiste en inbox_recepcion_amqp y genera anomalía con event_id NULL")
    void test03_mensajeInvalidoSinEventId() throws Exception {
        InboxDurableRepository repo = createInboxRepo();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        byte[] malformedBytes = "{bad json event".getBytes(StandardCharsets.UTF_8);
        String sha256 = "3333333333333333333333333333333333333333333333333333333333333333";

        // Registrar recepción con event_id NULL
        long idRecepcion = repo.registrarRecepcionV6(
                now,
                null,
                malformedBytes,
                sha256,
                null,
                null,
                null,
                false,
                "scs.judicial.malformed",
                null
        );
        assertThat(idRecepcion).isPositive();

        // Registrar anomalía con event_id NULL llamando a la función de V5/V6
        String idempotencyKey = "ANOMALY_MALFORMED:" + UUID.randomUUID();
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_app", "app_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT reports.fn_registrar_anomalia(?, ?, ?, NULL, NULL, NULL, NULL, NULL, NULL, ?, ?, ?, ?, ?, NULL)")) {
            ps.setString(1, idempotencyKey);
            ps.setLong(2, idRecepcion);
            ps.setObject(3, now);
            ps.setString(4, "MALFORMED_NO_ID");
            ps.setString(5, "ALTA");
            ps.setString(6, "MENSAJE");
            ps.setBytes(7, malformedBytes);
            ps.setString(8, "Payload no contiene un JSON válido ni eventId");
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
        }

        // Comprobar con migrator que ambas tablas persistieron
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT event_id, tipo_anomalia FROM reports.anomalia_evento WHERE idempotency_key = ?")) {
            ps.setString(1, idempotencyKey);
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getObject("event_id")).isNull();
            assertThat(rs.getString("tipo_anomalia")).isEqualTo("MALFORMED_NO_ID");
        }
    }

    @Test
    @Order(4)
    @DisplayName("4. Canonización y hash RFC 8785 determinista: claves desordenadas generan idéntico hash")
    void test04_canonizacionYHashRfc8785() {
        Rfc8785Canonicalizer canonicalizer = new Rfc8785Canonicalizer(new JacksonConfig().objectMapper());

        String jsonA = "{\"b\":\"segundo\",\"a\":\"primero\",\"c\":[1,2]}";
        String jsonB = "{\"c\":[1,2],\"a\":\"primero\",\"b\":\"segundo\"}";

        CanonicalizationResult resA = canonicalizer.canonicalizeJson(jsonA);
        CanonicalizationResult resB = canonicalizer.canonicalizeJson(jsonB);

        assertThat(resA.getCanonicalString()).isEqualTo(resB.getCanonicalString());
        assertThat(resA.getSha256Hex()).isEqualTo(resB.getSha256Hex());
    }

    @Test
    @Order(5)
    @DisplayName("5. Primer intento registrado: fn_adquirir_lease inicializa con intentos=1 y estado RESERVADO")
    void test05_primerIntentoRegistrado() {
        LeaseFencingRepository repo = createFencingRepo();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        LeaseAcquisitionResult res = repo.adquirirLease(eventId, 100L, now, "4".repeat(64), 60);

        assertThat(res.isAdquirido()).isTrue();
        assertThat(res.intentos()).isEqualTo(1);
        assertThat(res.fenceVersion()).isEqualTo(1L);
        assertThat(res.estadoInbox()).isEqualTo("RESERVADO");
    }

    @Test
    @Order(6)
    @DisplayName("6. Programación Full Jitter: cálculo acotado para reintento n=0 en [0, 5000 ms]")
    void test06_programacionFullJitter() {
        FullJitterBackoff backoff = new FullJitterBackoff();
        OffsetDateTime base = OffsetDateTime.now(ZoneOffset.UTC);

        long delayMs = backoff.calcularEsperaMilisegundos(0);
        assertThat(delayMs).isBetween(0L, 5000L);

        OffsetDateTime proximo = backoff.calcularProximoIntento(0, base);
        assertThat(proximo).isAfterOrEqualTo(base);
        assertThat(proximo).isBeforeOrEqualTo(base.plusSeconds(5).plusNanos(999_999_999));
    }

    @Test
    @Order(7)
    @DisplayName("7. Progresión de reintentos (n=0..3): intentos incrementa secuencialmente de 1 a 5")
    void test07_cadaUnoDeLosCuatroReintentos() {
        LeaseFencingRepository fencingRepo = createFencingRepo();
        InboxDurableRepository inboxRepo = createInboxRepo();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        byte[] payload = "{\"test\":\"retry_progression\"}".getBytes(StandardCharsets.UTF_8);

        // Primero registrar la recepción en inbox_recepcion_amqp para el JOIN de reclamar
        long idRx = inboxRepo.registrarRecepcionV6(
                now, eventId, payload, "5".repeat(64), null, payload, "5".repeat(64), true, "rk", "mid");

        // Intento 1 inicial
        LeaseAcquisitionResult lease = fencingRepo.adquirirLease(eventId, idRx, now, "5".repeat(64), 60);
        assertThat(lease.intentos()).isEqualTo(1);

        // Fallo 1 -> Reintento 1 (n=0): proximoIntento en el pasado para reclamar de inmediato
        TransientFailureResult f1 = inboxRepo.registrarFalloTransitorio(
                eventId, lease.leaseToken(), lease.fenceVersion(), now.minusSeconds(1), "Error 1");
        assertThat(f1.resultado()).isEqualTo("REINTENTO_PROGRAMADO");
        assertThat(f1.intentos()).isEqualTo(1); // intentos previos antes de la próxima reclamación

        // Simular que el sweeper/worker reclama para el intento 2
        List<InboxClaimRecord> claims2 = inboxRepo.reclamarInboxPendientes(1, 60, "w1");
        InboxClaimRecord rec2 = claims2.stream().filter(c -> c.eventId().equals(eventId)).findFirst().orElseThrow();
        assertThat(rec2.intentos()).isEqualTo(2);

        // Fallo 2 -> Reintento 2 (n=1)
        inboxRepo.registrarFalloTransitorio(eventId, rec2.leaseToken(), rec2.fenceVersion(), now.minusSeconds(1), "Error 2");
        List<InboxClaimRecord> claims3 = inboxRepo.reclamarInboxPendientes(1, 60, "w1");
        InboxClaimRecord rec3 = claims3.stream().filter(c -> c.eventId().equals(eventId)).findFirst().orElseThrow();
        assertThat(rec3.intentos()).isEqualTo(3);

        // Fallo 3 -> Reintento 3 (n=2)
        inboxRepo.registrarFalloTransitorio(eventId, rec3.leaseToken(), rec3.fenceVersion(), now.minusSeconds(1), "Error 3");
        List<InboxClaimRecord> claims4 = inboxRepo.reclamarInboxPendientes(1, 60, "w1");
        InboxClaimRecord rec4 = claims4.stream().filter(c -> c.eventId().equals(eventId)).findFirst().orElseThrow();
        assertThat(rec4.intentos()).isEqualTo(4);

        // Fallo 4 -> Reintento 4 (n=3)
        inboxRepo.registrarFalloTransitorio(eventId, rec4.leaseToken(), rec4.fenceVersion(), now.minusSeconds(1), "Error 4");
        List<InboxClaimRecord> claims5 = inboxRepo.reclamarInboxPendientes(1, 60, "w1");
        InboxClaimRecord rec5 = claims5.stream().filter(c -> c.eventId().equals(eventId)).findFirst().orElseThrow();
        assertThat(rec5.intentos()).isEqualTo(5);
    }

    @Test
    @Order(8)
    @DisplayName("8. Agotamiento del quinto intento: marca ANOMALO y rechaza más reintentos")
    void test08_agotamientoDelQuintoIntento() throws Exception {
        InboxDurableRepository inboxRepo = createInboxRepo();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        // Insertar directamente un registro que ya alcanzó intentos = 5
        UUID leaseToken = UUID.randomUUID();
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO reports.inbox_deduplicacion " +
                             "(event_id, id_recepcion, received_at, canonical_hash, estado_inbox, lease_token, fence_version, " +
                             "leased_at, lease_expires_at, intentos, first_received_at) " +
                             "VALUES (?, 300, ?, ?, 'RESERVADO', ?, 5, ?, ?, 5, ?)")) {
            ps.setObject(1, eventId);
            ps.setObject(2, now);
            ps.setString(3, "6".repeat(64));
            ps.setObject(4, leaseToken);
            ps.setObject(5, now);
            ps.setObject(6, now.plusSeconds(60));
            ps.setObject(7, now);
            ps.executeUpdate();
        }

        // Registrar fallo cuando intentos ya es 5
        TransientFailureResult f5 = inboxRepo.registrarFalloTransitorio(
                eventId, leaseToken, 5L, now.plusSeconds(30), "Fallo terminal persistente");

        assertThat(f5.resultado()).isEqualTo("MAX_INTENTOS_EXCEDIDO");
        assertThat(f5.estadoInbox()).isEqualTo("ANOMALO");

        // Comprobar estado en BD
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT estado_inbox, motivo_ultimo_fallo FROM reports.inbox_deduplicacion WHERE event_id = ?")) {
            ps.setObject(1, eventId);
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString("estado_inbox")).isEqualTo("ANOMALO");
            assertThat(rs.getString("motivo_ultimo_fallo")).contains("Fallo terminal");
        }
    }

    @Test
    @Order(9)
    @DisplayName("9. Reinicio con trabajos pendientes: persisten en BD y son reclamables tras reconexión")
    void test09_reinicioConTrabajosPendientes() throws Exception {
        UUID eventId = UUID.randomUUID();
        OffsetDateTime pastTime = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(2);

        // Insertar recepción e inbox_deduplicacion pendiente
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement psRx = conn.prepareStatement(
                     "INSERT INTO reports.inbox_recepcion_amqp " +
                             "(received_at, raw_message_bytes, raw_payload_sha256, estado_recepcion, routing_key) " +
                             "VALUES (?, 'payload_restart'::bytea, '7777777777777777777777777777777777777777777777777777777777777777', 'RECIBIDO', 'key') RETURNING id_recepcion")) {
            psRx.setObject(1, pastTime);
            ResultSet rsRx = psRx.executeQuery();
            rsRx.next();
            long idRx = rsRx.getLong("id_recepcion");

            try (PreparedStatement psDedup = conn.prepareStatement(
                    "INSERT INTO reports.inbox_deduplicacion " +
                            "(event_id, id_recepcion, received_at, canonical_hash, estado_inbox, lease_token, fence_version, " +
                            "leased_at, lease_expires_at, intentos, first_received_at, proximo_intento_en) " +
                            "VALUES (?, ?, ?, ?, 'RESERVADO', ?, 1, ?, ?, 1, ?, ?)")) {
                psDedup.setObject(1, eventId);
                psDedup.setLong(2, idRx);
                psDedup.setObject(3, pastTime);
                psDedup.setString(4, "7".repeat(64));
                psDedup.setObject(5, UUID.randomUUID());
                psDedup.setObject(6, pastTime.minusSeconds(60)); // leased_at
                psDedup.setObject(7, pastTime.minusSeconds(10)); // lease_expires_at > leased_at (cumple chk_inbox_dedup_lease_expiry)
                psDedup.setObject(8, pastTime);
                psDedup.setObject(9, pastTime); // proximo_intento_en vencido
                psDedup.executeUpdate();
            }
        }

        // Crear nueva instancia de repositorio (simula reinicio limpio de la aplicación)
        InboxDurableRepository freshRepo = new InboxDurableRepository(new JdbcTemplate(createDataSourceAsApp()));
        List<InboxClaimRecord> claimed = freshRepo.reclamarInboxPendientes(10, 60, "worker-post-restart");

        assertThat(claimed).anyMatch(c -> c.eventId().equals(eventId));
    }

    @Test
    @Order(10)
    @DisplayName("10. Reclamación concurrente por dos workers: FOR UPDATE SKIP LOCKED entrega conjuntos disjuntos")
    void test10_reclamacionConcurrentePorDosWorkers() throws Exception {
        int totalItems = 10;
        List<UUID> insertedEventIds = new ArrayList<>();
        OffsetDateTime pastTime = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(2);

        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass")) {
            for (int i = 0; i < totalItems; i++) {
                UUID eid = UUID.randomUUID();
                insertedEventIds.add(eid);

                long idRx;
                try (PreparedStatement psRx = conn.prepareStatement(
                        "INSERT INTO reports.inbox_recepcion_amqp " +
                                "(received_at, raw_message_bytes, raw_payload_sha256, estado_recepcion, routing_key) " +
                                "VALUES (?, 'concurrent_test'::bytea, '8888888888888888888888888888888888888888888888888888888888888888', 'RECIBIDO', 'key') RETURNING id_recepcion")) {
                    psRx.setObject(1, pastTime);
                    ResultSet rsRx = psRx.executeQuery();
                    rsRx.next();
                    idRx = rsRx.getLong("id_recepcion");
                }

                try (PreparedStatement psDedup = conn.prepareStatement(
                        "INSERT INTO reports.inbox_deduplicacion " +
                                "(event_id, id_recepcion, received_at, canonical_hash, estado_inbox, lease_token, fence_version, " +
                                "leased_at, lease_expires_at, intentos, first_received_at, proximo_intento_en) " +
                                "VALUES (?, ?, ?, ?, 'RESERVADO', ?, 1, ?, ?, 1, ?, ?)")) {
                    psDedup.setObject(1, eid);
                    psDedup.setLong(2, idRx);
                    psDedup.setObject(3, pastTime);
                    psDedup.setString(4, "8".repeat(64));
                    psDedup.setObject(5, UUID.randomUUID());
                    psDedup.setObject(6, pastTime.minusSeconds(60)); // leased_at
                    psDedup.setObject(7, pastTime.minusSeconds(10)); // lease_expires_at > leased_at
                    psDedup.setObject(8, pastTime);
                    psDedup.setObject(9, pastTime);
                    psDedup.executeUpdate();
                }
            }
        }

        InboxDurableRepository repo = createInboxRepo();
        List<UUID> claimedByWorker1 = Collections.synchronizedList(new ArrayList<>());
        List<UUID> claimedByWorker2 = Collections.synchronizedList(new ArrayList<>());

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch latchStart = new CountDownLatch(1);
        CountDownLatch latchDone = new CountDownLatch(2);

        executor.submit(() -> {
            try {
                latchStart.await();
                List<InboxClaimRecord> batch = repo.reclamarInboxPendientes(10, 60, "worker-concurrente-1");
                batch.forEach(b -> claimedByWorker1.add(b.eventId()));
            } catch (Exception ignored) {
            } finally {
                latchDone.countDown();
            }
        });

        executor.submit(() -> {
            try {
                latchStart.await();
                List<InboxClaimRecord> batch = repo.reclamarInboxPendientes(10, 60, "worker-concurrente-2");
                batch.forEach(b -> claimedByWorker2.add(b.eventId()));
            } catch (Exception ignored) {
            } finally {
                latchDone.countDown();
            }
        });

        latchStart.countDown();
        boolean finished = latchDone.await(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(finished).isTrue();

        // Verificar que los conjuntos sean disjuntos entre worker 1 y worker 2
        Set<UUID> intersection = new HashSet<>(claimedByWorker1);
        intersection.retainAll(claimedByWorker2);
        assertThat(intersection)
                .as("FOR UPDATE SKIP LOCKED debe garantizar que ningún evento sea reclamado por dos workers simultáneos")
                .isEmpty();

        // Verificar que entre ambos se procesaron los items
        Set<UUID> union = new HashSet<>(claimedByWorker1);
        union.addAll(claimedByWorker2);
        assertThat(union).containsAll(insertedEventIds);
    }

    @Test
    @Order(11)
    @DisplayName("11. Lease vencida recuperada atómicamente: actualiza worker_id y extiende lease_expires_at")
    void test11_leaseVencidaRecuperadaAtomicamente() throws Exception {
        UUID eventId = UUID.randomUUID();
        OffsetDateTime pastTime = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(2);

        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass")) {
            long idRx;
            try (PreparedStatement psRx = conn.prepareStatement(
                    "INSERT INTO reports.inbox_recepcion_amqp " +
                            "(received_at, raw_message_bytes, raw_payload_sha256, estado_recepcion, routing_key) " +
                            "VALUES (?, 'payload_expired'::bytea, '9999999999999999999999999999999999999999999999999999999999999999', 'RECIBIDO', 'key') RETURNING id_recepcion")) {
                psRx.setObject(1, pastTime);
                ResultSet rsRx = psRx.executeQuery();
                rsRx.next();
                idRx = rsRx.getLong("id_recepcion");
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO reports.inbox_deduplicacion " +
                            "(event_id, id_recepcion, received_at, canonical_hash, estado_inbox, lease_token, fence_version, " +
                            "leased_at, lease_expires_at, intentos, first_received_at, worker_id, proximo_intento_en) " +
                            "VALUES (?, ?, ?, ?, 'RESERVADO', ?, 1, ?, ?, 1, ?, 'stale-worker', ?)")) {
                ps.setObject(1, eventId);
                ps.setLong(2, idRx);
                ps.setObject(3, pastTime);
                ps.setString(4, "9".repeat(64));
                ps.setObject(5, UUID.randomUUID());
                ps.setObject(6, pastTime.minusSeconds(60));
                ps.setObject(7, pastTime.minusSeconds(10)); // expiró en el pasado pero > leased_at
                ps.setObject(8, pastTime);
                ps.setObject(9, pastTime);
                ps.executeUpdate();
            }
        }

        InboxDurableRepository repo = createInboxRepo();
        List<InboxClaimRecord> claimed = repo.reclamarInboxPendientes(1, 120, "new-active-worker");

        assertThat(claimed).anyMatch(c -> c.eventId().equals(eventId));

        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT worker_id, fence_version, lease_expires_at FROM reports.inbox_deduplicacion WHERE event_id = ?")) {
            ps.setObject(1, eventId);
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString("worker_id")).isEqualTo("new-active-worker");
            assertThat(rs.getLong("fence_version")).isEqualTo(2L);
            assertThat(rs.getObject("lease_expires_at", OffsetDateTime.class)).isAfter(OffsetDateTime.now(ZoneOffset.UTC));
        }
    }

    @Test
    @Order(12)
    @DisplayName("12. Worker zombi con fencing obsoleto: intento de confirmar es rechazado")
    void test12_workerZombiConFencingObsoletoRechazado() {
        LeaseFencingRepository fencingRepo = createFencingRepo();
        InboxDurableRepository inboxRepo = createInboxRepo();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        byte[] payload = "{\"test\":\"zombie\"}".getBytes(StandardCharsets.UTF_8);

        long idRx = inboxRepo.registrarRecepcionV6(
                now, eventId, payload, "a".repeat(64), null, payload, "a".repeat(64), true, "rk", "mid");

        // Worker 1 adquiere lease (fence_version = 1)
        LeaseAcquisitionResult leaseW1 = fencingRepo.adquirirLease(eventId, idRx, now, "a".repeat(64), 30);
        assertThat(leaseW1.fenceVersion()).isEqualTo(1L);

        // Worker 1 se 'duerme' y la lease es recuperada por otro worker que incrementa fence_version a 2
        inboxRepo.registrarFalloTransitorio(eventId, leaseW1.leaseToken(), leaseW1.fenceVersion(), now.minusSeconds(1), "Simular timeout");
        List<InboxClaimRecord> claimW2 = inboxRepo.reclamarInboxPendientes(1, 60, "worker-2");
        InboxClaimRecord recW2 = claimW2.stream().filter(c -> c.eventId().equals(eventId)).findFirst().orElseThrow();
        assertThat(recW2.fenceVersion()).isEqualTo(2L);

        // Worker zombi 1 despierta e intenta confirmar con su fence_version = 1 obsoleto
        boolean confirmedByZombie = fencingRepo.confirmarEvento(eventId, leaseW1.leaseToken(), leaseW1.fenceVersion());
        assertThat(confirmedByZombie)
                .as("Worker con fence_version obsoleto no debe poder confirmar el evento")
                .isFalse();

        // Worker 2 con token y fence_version válidos puede transicionar y confirmar
        fencingRepo.transicionarInbox(eventId, recW2.leaseToken(), recW2.fenceVersion(), "RESERVADO", "VALIDADO", "a".repeat(64));
        fencingRepo.transicionarInbox(eventId, recW2.leaseToken(), recW2.fenceVersion(), "VALIDADO", "EN_PROCESO", "a".repeat(64));
        boolean confirmedByW2 = fencingRepo.confirmarEvento(eventId, recW2.leaseToken(), recW2.fenceVersion());
        assertThat(confirmedByW2).isTrue();
    }

    @Test
    @Order(13)
    @DisplayName("13. Rollback de TX-2 sin pérdida de TX-1: inbox_recepcion_amqp sobrevive intacto")
    void test13_rollbackTx2SinPerdidaTx1() throws Exception {
        InboxDurableRepository repo = createInboxRepo();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        byte[] payload = "{\"tx\":\"boundary_test\"}".getBytes(StandardCharsets.UTF_8);

        // TX-1: Recepción confirmada en su propia transacción
        long idRx = repo.registrarRecepcionV6(
                now, eventId, payload, "b".repeat(64), null, payload, "b".repeat(64), true, "rk", "mid");
        assertThat(idRx).isPositive();

        // TX-2: Intento de procesamiento que hace ROLLBACK
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_app", "app_pass")) {
            conn.setAutoCommit(false);
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT reports.fn_registrar_candidato(?, 'EXPEDIENTE', 'EXP-ROLLBACK', 1::bigint, '{\"data\":1}'::jsonb, ?, 20)")) {
                ps.setObject(1, eventId);
                ps.setString(2, "b".repeat(64));
                ps.executeQuery();
            }
            conn.rollback(); // Rollback explícito de TX-2
        }

        // Comprobar con migrator que la recepción en TX-1 sigue intacta
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT count(*) FROM reports.inbox_recepcion_amqp WHERE id_recepcion = ?")) {
            ps.setLong(1, idRx);
            ResultSet rs = ps.executeQuery();
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(1);
        }
    }

    @Test
    @Order(14)
    @DisplayName("14. Anomalía durable tras rollback: persiste en anomalia_evento")
    void test14_anomaliaDurableTrasRollback() throws Exception {
        String idempotencyKey = "ANOMALY_ROLLBACK_SURVIVE:" + UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        // Transacción de negocio con fallo
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_app", "app_pass")) {
            conn.setAutoCommit(false);
            // Simular fallo y registrar anomalía en conexión/transacción separada antes del rollback
            try (Connection connAnomaly = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_app", "app_pass");
                 PreparedStatement psAnomaly = connAnomaly.prepareStatement(
                         "SELECT reports.fn_registrar_anomalia(?, 1, ?, ?, NULL, 'EXPEDIENTE', 'EXP-01', 1, 2, 'ERROR_ROLLBACK', 'MEDIA', 'EVENTO', 'BYTES'::bytea, 'Error', NULL)")) {
                psAnomaly.setString(1, idempotencyKey);
                psAnomaly.setObject(2, now);
                psAnomaly.setObject(3, UUID.randomUUID());
                psAnomaly.executeQuery();
            }

            // La transacción principal de negocio hace rollback
            conn.rollback();
        }

        // La anomalía debe persistir
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT count(*) FROM reports.anomalia_evento WHERE idempotency_key = ?")) {
            ps.setString(1, idempotencyKey);
            ResultSet rs = ps.executeQuery();
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(1);
        }
    }

    @Test
    @Order(15)
    @DisplayName("15. Publicación terminal pendiente registrada en inbox_dlq_outbox")
    void test15_publicacionTerminalPendienteRegistradaEnDlqOutbox() throws Exception {
        DlqOutboxRepository dlqRepo = createDlqRepo();
        String idempotencyKey = "DLQ_PENDIENTE:" + UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        byte[] payload = "{\"msg\":\"dlq_terminal\"}".getBytes(StandardCharsets.UTF_8);

        long idDlq = dlqRepo.registrarDlqOutbox(
                idempotencyKey,
                eventId,
                600L,
                "scs.judicial.exchange",
                "scs.judicial.expediente.dlq",
                payload,
                "Excedido máximo de 5 intentos",
                5
        );

        assertThat(idDlq).isPositive();

        // Verificar estado PENDIENTE con migrator
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT estado_publicacion, intentos_fallidos, routing_key FROM reports.inbox_dlq_outbox WHERE id_dlq = ?")) {
            ps.setLong(1, idDlq);
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString("estado_publicacion")).isEqualTo("PENDIENTE");
            assertThat(rs.getInt("intentos_fallidos")).isEqualTo(5);
            assertThat(rs.getString("routing_key")).isEqualTo("scs.judicial.expediente.dlq");
        }
    }

    @Test
    @Order(16)
    @DisplayName("16. Caída después de registrar publicación pendiente: fn_reclamar_dlq_outbox la recupera")
    void test16_caidaDespuesDeRegistrarPublicacionPendienteReclamacion() {
        DlqOutboxRepository dlqRepo = createDlqRepo();
        String idempotencyKey = "DLQ_RECLAMAR:" + UUID.randomUUID();
        UUID eventId = UUID.randomUUID();

        long idDlq = dlqRepo.registrarDlqOutbox(
                idempotencyKey,
                eventId,
                601L,
                "scs.exchange",
                "scs.dlq",
                "raw_bytes".getBytes(),
                "Error en proceso",
                5
        );
        assertThat(idDlq).isPositive();

        // Sweeper reclama mensajes pendientes
        List<DlqClaimRecord> lotes = dlqRepo.reclamarDlqOutbox(10, 60, "dlq-sweeper-1");
        assertThat(lotes).anyMatch(l -> l.idDlq() == idDlq);
    }

    @Test
    @Order(17)
    @DisplayName("17. Idempotencia de publicación DLQ: misma idempotency_key actualiza sin duplicar filas")
    void test17_idempotenciaDePublicacionDlq() {
        DlqOutboxRepository dlqRepo = createDlqRepo();
        String idempotencyKey = "DLQ_IDEMPOTENT:" + UUID.randomUUID();
        UUID eventId = UUID.randomUUID();

        long id1 = dlqRepo.registrarDlqOutbox(
                idempotencyKey, eventId, 700L, "ex", "rk", "b1".getBytes(), "Error 1", 5);
        long id2 = dlqRepo.registrarDlqOutbox(
                idempotencyKey, eventId, 700L, "ex", "rk", "b2".getBytes(), "Error 2", 5);

        assertThat(id1).isEqualTo(id2);
    }

    @Test
    @Order(18)
    @DisplayName("18. Privilegios efectivos de roles: reports_app puede ejecutar funciones pero no DML directo")
    void test18_privilegiosEfectivosDeRoles() throws Exception {
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_app", "app_pass")) {
            // Intento de INSERT directo en inbox_dlq_outbox debe fallar
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO reports.inbox_dlq_outbox " +
                            "(idempotency_key, exchange_name, routing_key, raw_message_bytes, motivo_error, intentos_fallidos) " +
                            "VALUES ('direct_key', 'ex', 'rk', 'bytes'::bytea, 'err', 1)")) {
                assertThatThrownBy(ps::executeUpdate)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("permission denied");
            }

            // Intento de TRUNCATE en inbox_recepcion_amqp debe fallar
            try (Statement stmt = conn.createStatement()) {
                assertThatThrownBy(() -> stmt.execute("TRUNCATE TABLE reports.inbox_recepcion_amqp"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("permission denied");
            }
        }
    }

    @Test
    @Order(19)
    @DisplayName("19. Auditoría append-only: triggers impiden UPDATE, DELETE y TRUNCATE")
    void test19_auditoriaAppendOnly() throws Exception {
        UUID operadorId = UUID.randomUUID();
        long idAuditoria;

        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO reports.log_auditoria_operacion " +
                             "(operador_id, operacion, entidad_afectada, id_entidad, detalles_json, trace_id) " +
                             "VALUES (?, 'TEST_AUDIT', 'INBOX', '1', '{}'::jsonb, 'trace-999') RETURNING id_auditoria")) {
            ps.setObject(1, operadorId);
            ResultSet rs = ps.executeQuery();
            rs.next();
            idAuditoria = rs.getLong("id_auditoria");

            // UPDATE debe fallar por trigger
            try (PreparedStatement psUp = conn.prepareStatement(
                    "UPDATE reports.log_auditoria_operacion SET operacion = 'MODIFIED' WHERE id_auditoria = ?")) {
                psUp.setLong(1, idAuditoria);
                assertThatThrownBy(psUp::executeUpdate)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("estrictamente inmutable");
            }

            // DELETE debe fallar por trigger
            try (PreparedStatement psDel = conn.prepareStatement(
                    "DELETE FROM reports.log_auditoria_operacion WHERE id_auditoria = ?")) {
                psDel.setLong(1, idAuditoria);
                assertThatThrownBy(psDel::executeUpdate)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("estrictamente inmutable");
            }

            // TRUNCATE debe fallar por trigger
            try (Statement stmt = conn.createStatement()) {
                assertThatThrownBy(() -> stmt.execute("TRUNCATE TABLE reports.log_auditoria_operacion"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("no puede ser truncado");
            }
        }
    }

    @Test
    @Order(20)
    @DisplayName("20. Coordinación con advisory locks existentes: L1 exclusivo bloquea a L1 compartido")
    void test20_coordinacionConAdvisoryLocksExistentes() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch lockRelease = new CountDownLatch(1);
        AtomicBoolean sharedLockBlocked = new AtomicBoolean(false);

        // Hilo 1: Adquiere L1 exclusivo (918273, 1) dentro de una transacción activa
        executor.submit(() -> {
            try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_app", "app_pass")) {
                conn.setAutoCommit(false);
                try (Statement stmt = conn.createStatement()) {
                    stmt.execute("SELECT pg_advisory_xact_lock(918273, 1)");
                }
                lockAcquired.countDown();
                // Mantener el lock hasta señal de liberación
                lockRelease.await(5, TimeUnit.SECONDS);
                conn.commit();
            } catch (Exception ignored) {
            }
        });

        lockAcquired.await(5, TimeUnit.SECONDS);

        // Hilo principal (Conexión 2): Intenta adquirir L1 compartido (no debe poder de inmediato)
        try (Connection conn2 = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_app", "app_pass")) {
            conn2.setAutoCommit(false);
            try (Statement stmt2 = conn2.createStatement()) {
                // pg_try_advisory_xact_lock_shared debe devolver false mientras Hilo 1 mantenga L1 exclusivo
                ResultSet rs = stmt2.executeQuery("SELECT pg_try_advisory_xact_lock_shared(918273, 1)");
                if (rs.next()) {
                    boolean acquiredShared = rs.getBoolean(1);
                    sharedLockBlocked.set(!acquiredShared);
                }
            }
            conn2.rollback();
        }

        lockRelease.countDown();
        executor.shutdown();

        assertThat(sharedLockBlocked.get())
                .as("L1 exclusivo debe impedir la adquisición de L1 compartido por concurrencia")
                .isTrue();
    }
}
