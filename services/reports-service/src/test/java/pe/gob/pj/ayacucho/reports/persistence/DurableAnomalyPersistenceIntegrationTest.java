package pe.gob.pj.ayacucho.reports.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import pe.gob.pj.ayacucho.reports.AbstractPostgreSqlIntegrationTest;
import pe.gob.pj.ayacucho.reports.persistence.anomaly.AnomalyPersistenceService;
import pe.gob.pj.ayacucho.reports.persistence.anomaly.AnomalyRecord;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas de Persistencia Durable de Anomalías (REQUIRES_NEW) (PostgreSQL 16)")
class DurableAnomalyPersistenceIntegrationTest extends AbstractPostgreSqlIntegrationTest {

    private DriverManagerDataSource createDataSource() {
        return new DriverManagerDataSource(postgres.getJdbcUrl(), "reports_app", "app_pass");
    }

    private JdbcTemplate createMigratorJdbcTemplate() {
        return new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass"));
    }

    @Test
    @Order(1)
    @DisplayName("1. La anomalía persiste intacta tras el ROLLBACK de la transacción principal")
    void test01_anomaliaSobreviveRollbackPrincipal() {
        DriverManagerDataSource ds = createDataSource();
        JdbcTemplate jdbcTemplate = new JdbcTemplate(ds);
        DataSourceTransactionManager txManager = new DataSourceTransactionManager(ds);
        AnomalyPersistenceService anomalyService = new AnomalyPersistenceService(jdbcTemplate, txManager);

        String idempotencyKey = "SURVIVE_ROLLBACK:" + UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        TransactionStatus mainTx = txManager.getTransaction(new DefaultTransactionDefinition());
        Long idAnomaliaRegistrada = null;
        try {
            // Se detecta una anomalía y se persiste en transacción independiente REQUIRES_NEW
            AnomalyRecord anomalia = anomalyService.registrarAnomaliaDurable(
                    idempotencyKey,
                    null,
                    now,
                    eventId,
                    null,
                    "EXPEDIENTE",
                    "EXP-001",
                    1L,
                    2L,
                    "TEST_ERROR",
                    "ALTA",
                    "EVENTO",
                    "RAW_BYTES_EVIDENCIA".getBytes(),
                    "Error descriptivo para auditoría",
                    null
            );
            idAnomaliaRegistrada = anomalia.idAnomalia();

            // Simulación de error en la transacción principal que fuerza rollback
            throw new RuntimeException("Fallo intencional para forzar rollback de la transacción principal");
        } catch (RuntimeException e) {
            txManager.rollback(mainTx);
        }

        // Verificación: la anomalía debe seguir existiendo en reports.anomalia_evento
        assertThat(idAnomaliaRegistrada).isNotNull();
        String query = "SELECT count(*) FROM reports.anomalia_evento WHERE idempotency_key = ?";
        Integer count = createMigratorJdbcTemplate().queryForObject(query, Integer.class, idempotencyKey);
        assertThat(count).isEqualTo(1);
    }

    @Test
    @Order(2)
    @DisplayName("2. La clave de idempotencia es estable y actualiza intentos_observados sin duplicar filas")
    void test02_idempotenciaClaveAnomalia() {
        DriverManagerDataSource ds = createDataSource();
        JdbcTemplate jdbcTemplate = new JdbcTemplate(ds);
        AnomalyPersistenceService anomalyService = new AnomalyPersistenceService(jdbcTemplate);

        String idempotencyKey = "IDEMPOTENT_KEY:" + UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        // Primer registro
        AnomalyRecord r1 = anomalyService.registrarAnomaliaDurable(
                idempotencyKey,
                null,
                now,
                UUID.randomUUID(),
                null,
                null,
                null,
                null,
                null,
                "TIPO_A",
                "MEDIA",
                "MENSAJE",
                "BYTES_1".getBytes(),
                "Error intento 1",
                null
        );
        assertThat(r1.esNuevo()).isTrue();
        assertThat(r1.intentosObservados()).isEqualTo(1);

        // Segundo registro con la misma clave de idempotencia
        AnomalyRecord r2 = anomalyService.registrarAnomaliaDurable(
                idempotencyKey,
                null,
                now,
                UUID.randomUUID(),
                null,
                null,
                null,
                null,
                null,
                "TIPO_A",
                "MEDIA",
                "MENSAJE",
                "BYTES_2".getBytes(),
                "Error intento 2",
                null
        );
        assertThat(r2.esNuevo()).isFalse();
        assertThat(r2.intentosObservados()).isEqualTo(2);
        assertThat(r2.idAnomalia()).isEqualTo(r1.idAnomalia());
    }

    @Test
    @Order(3)
    @DisplayName("3. Anomalía admite event_id NULL para tramas malformadas y preserva bytes originales")
    void test03_anomaliaAdmiteEventIdNulo() throws Exception {
        DriverManagerDataSource ds = createDataSource();
        JdbcTemplate jdbcTemplate = new JdbcTemplate(ds);
        AnomalyPersistenceService anomalyService = new AnomalyPersistenceService(jdbcTemplate);

        String idempotencyKey = "MALFORMED:" + UUID.randomUUID();
        byte[] malformedBytes = new byte[]{0x00, 0x11, 0x22, 0x33, (byte) 0xFF};

        AnomalyRecord record = anomalyService.registrarAnomaliaDurable(
                idempotencyKey,
                null,
                OffsetDateTime.now(ZoneOffset.UTC),
                null, // event_id NULL
                null,
                null,
                null,
                null,
                null,
                "MALFORMED_AMQP_FRAME",
                "CRITICA",
                "MENSAJE",
                malformedBytes,
                "Trama corrupta que no pudo ser deserializada a JSON",
                null
        );

        assertThat(record.idAnomalia()).isPositive();

        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT event_id, raw_message_bytes FROM reports.anomalia_evento WHERE id_anomalia = ?")) {
            ps.setLong(1, record.idAnomalia());
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getObject("event_id")).isNull();
            assertThat(rs.getBytes("raw_message_bytes")).isEqualTo(malformedBytes);
        }
    }

    @Test
    @Order(4)
    @DisplayName("4. Detección concurrente de la misma anomalía resuelve ordenadamente sin errores de unicidad")
    void test04_deteccionConcurrenteMismaAnomalia() throws Exception {
        DriverManagerDataSource ds = createDataSource();
        JdbcTemplate jdbcTemplate = new JdbcTemplate(ds);
        AnomalyPersistenceService anomalyService = new AnomalyPersistenceService(jdbcTemplate);

        String sharedKey = "CONCURRENT:" + UUID.randomUUID();
        int threads = 5;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch finishLatch = new CountDownLatch(threads);
        AtomicInteger successCount = new AtomicInteger(0);

        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    anomalyService.registrarAnomaliaDurable(
                            sharedKey,
                            null,
                            OffsetDateTime.now(ZoneOffset.UTC),
                            UUID.randomUUID(),
                            null,
                            "CONCURRENT_AGG",
                            "AGG_001",
                            null,
                            null,
                            "CONCURRENT_ANOMALY",
                            "MEDIA",
                            "AGREGADO",
                            "BYTES".getBytes(),
                            "Error concurrente",
                            null
                    );
                    successCount.incrementAndGet();
                } catch (Exception e) {
                    // ignorar
                } finally {
                    finishLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        boolean completed = finishLatch.await(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(completed).isTrue();
        assertThat(successCount.get()).isEqualTo(threads);

        // Debe haber exactamente 1 fila con intentos_observados = threads
        String query = "SELECT intentos_observados FROM reports.anomalia_evento WHERE idempotency_key = ?";
        Integer observed = createMigratorJdbcTemplate().queryForObject(query, Integer.class, sharedKey);
        assertThat(observed).isEqualTo(threads);
    }
}
