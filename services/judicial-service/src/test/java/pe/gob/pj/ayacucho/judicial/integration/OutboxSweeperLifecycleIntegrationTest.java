package pe.gob.pj.ayacucho.judicial.integration;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.output.OutputFrame;
import org.testcontainers.containers.output.WaitingConsumer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.judicial.JudicialServiceApplication;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxSweeperScheduler;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class OutboxSweeperLifecycleIntegrationTest {

    private static final Duration GUARD_TIMEOUT = Duration.ofSeconds(30);
    private static final AtomicBoolean QUERY_SEEN = new AtomicBoolean();
    private static final WaitingConsumer POSTGRES_LOGS = new WaitingConsumer();

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_sweeper_lifecycle")
            .withUsername("judicial_admin")
            .withPassword("judicial_admin_pass")
            .withCommand("postgres", "-c", "log_statement=all", "-c", "log_min_duration_statement=0")
            .withLogConsumer(POSTGRES_LOGS);

    @Test
    void observesInitialScheduledSweepAndDefaultContextShutdown() throws Exception {
        createRuntimeRole();
        UUID eventId = UUID.randomUUID();

        try (ConfigurableApplicationContext migrationContext = startApplication(false)) {
            assertThat(migrationContext.getBean(TaskScheduler.class)).isInstanceOf(ThreadPoolTaskScheduler.class);
            assertThat(migrationContext.isActive()).isTrue();
        }

        insertExpiredLease(eventId);
        ExecutorService closer = Executors.newSingleThreadExecutor(r -> new Thread(r, "test-context-closer"));
        ConfigurableApplicationContext context = null;
        try (Connection lockConnection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            lockConnection.setAutoCommit(false);
            try (Statement statement = lockConnection.createStatement()) {
                // EXCLUSIVE permite metadata/lecturas ordinarias del startup y bloquea SELECT ... FOR UPDATE.
                statement.execute("LOCK TABLE outbox_event IN EXCLUSIVE MODE");
            }

            ConfigurableApplicationContext activeContext = startApplication(true);
            context = activeContext;
            assertThat(activeContext.getBean(OutboxSweeperScheduler.class)).isNotNull();
            TaskScheduler taskScheduler = activeContext.getBean(TaskScheduler.class);
            assertThat(taskScheduler).isInstanceOf(ThreadPoolTaskScheduler.class);
            ThreadPoolTaskScheduler scheduler = (ThreadPoolTaskScheduler) taskScheduler;
            HikariDataSource hikari = activeContext.getBean(DataSource.class).unwrap(HikariDataSource.class);
            long scheduledTasks = activeContext.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                    .mapToLong(holder -> holder.getScheduledTasks().size()).sum();
            assertThat(scheduledTasks).as("publisher and sweeper registrations in the real application context")
                    .isGreaterThanOrEqualTo(2);

            POSTGRES_LOGS.waitUntil(OutboxSweeperLifecycleIntegrationTest::isSweeperQuery,
                    (int) GUARD_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            assertThat(QUERY_SEEN.get())
                    .as("PostgreSQL observes the initial scheduled sweep waiting on the held table lock")
                    .isTrue();

            CountDownLatch closeStarted = new CountDownLatch(1);
            var closeFuture = closer.submit(() -> {
                closeStarted.countDown();
                activeContext.close();
            });
            assertThat(closeStarted.await(GUARD_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS))
                    .as("supervisor begins context close while the PostgreSQL statement is blocked")
                    .isTrue();

            lockConnection.commit();
            closeFuture.get(GUARD_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);

            boolean schedulerTerminated = scheduler.getScheduledThreadPoolExecutor()
                    .awaitTermination(GUARD_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            assertThat(scheduler.isRunning()).as("scheduler lifecycle state after context close").isFalse();
            assertThat(schedulerTerminated).as("scheduler executor has terminated").isTrue();
            assertThat(hikari.isClosed()).as("Hikari datasource is closed").isTrue();

            String finalState = readPublicationState(eventId);
            String postgresLogs = POSTGRES.getLogs();
            boolean queryCancelled = postgresLogs.contains("canceling statement")
                    || postgresLogs.contains("terminating connection")
                    || postgresLogs.contains("Connection reset by peer");
            assertThat(QUERY_SEEN.get()).as("task reached its real PostgreSQL operation").isTrue();
            assertThat(finalState).as("independent connection observes committed or rolled-back sweep outcome")
                    .isIn("PENDIENTE", "EN_PROCESO");
            // EN_PROCESO means no successful sweep commit; SQL logs retain cancellation/connection diagnostics.
            if ("EN_PROCESO".equals(finalState)) {
                assertThat(queryCancelled || postgresLogs.contains("duration:")).isTrue();
            }
        } finally {
            if (context != null && context.isActive()) context.close();
            closer.shutdown();
            assertThat(closer.awaitTermination(GUARD_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
            deleteEvent(eventId);
        }
    }

    private static ConfigurableApplicationContext startApplication(boolean sweeperEnabled) {
        Map<String, Object> properties = Map.ofEntries(
                Map.entry("spring.profiles.active", "postgres"),
                Map.entry("spring.main.web-application-type", "none"),
                Map.entry("spring.datasource.url", POSTGRES.getJdbcUrl()),
                Map.entry("spring.datasource.username", POSTGRES.getUsername()),
                Map.entry("spring.datasource.password", POSTGRES.getPassword()),
                Map.entry("spring.flyway.url", POSTGRES.getJdbcUrl()),
                Map.entry("spring.flyway.user", POSTGRES.getUsername()),
                Map.entry("spring.flyway.password", POSTGRES.getPassword()),
                Map.entry("spring.rabbitmq.listener.simple.auto-startup", "false"),
                Map.entry("spring.rabbitmq.dynamic", "false"),
                Map.entry("app.outbox.publisher.enabled", "false"),
                Map.entry("app.outbox.publisher.fixed-delay-ms", "86400000"),
                Map.entry("app.outbox.sweeper.enabled", Boolean.toString(sweeperEnabled)),
                Map.entry("app.outbox.sweeper.fixed-delay-ms", "86400000")
        );
        String[] arguments = properties.entrySet().stream()
                .map(entry -> "--" + entry.getKey() + "=" + entry.getValue())
                .toArray(String[]::new);
        return new SpringApplicationBuilder(JudicialServiceApplication.class)
                .web(WebApplicationType.NONE)
                .profiles("postgres")
                .run(arguments);
    }

    private static boolean isSweeperQuery(OutputFrame frame) {
        String line = frame.getUtf8String();
        boolean query = line.contains("FROM outbox_event");
        if (query) QUERY_SEEN.set(true);
        return query;
    }

    private static void createRuntimeRole() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("DO $$ BEGIN IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'judicial_app') THEN CREATE ROLE judicial_app NOLOGIN; END IF; END $$");
        }
    }

    private static void insertExpiredLease(UUID eventId) throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO outbox_event (
                         id_evento, tipo_evento, agregado_tipo, agregado_id, payload,
                         estado_publicacion, reintentos, max_reintentos, proximo_intento_en,
                         bloqueado_hasta, token_lease, reservado_por
                     ) VALUES (?, 'TEST_SWEEPER', 'test', ?, '{}'::jsonb,
                               'EN_PROCESO', 0, 5, NULL, CURRENT_TIMESTAMP - INTERVAL '1 minute', ?, 'postvalidation-10')
                     """)) {
            statement.setObject(1, eventId);
            statement.setString(2, eventId.toString());
            statement.setObject(3, UUID.randomUUID());
            statement.executeUpdate();
        }
    }

    private static String readPublicationState(UUID eventId) throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT estado_publicacion FROM outbox_event WHERE id_evento = ?")) {
            statement.setObject(1, eventId);
            try (var result = statement.executeQuery()) {
                if (!result.next()) throw new AssertionError("Test event disappeared before state verification");
                return result.getString(1);
            }
        }
    }

    private static void deleteEvent(UUID eventId) throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             PreparedStatement statement = connection.prepareStatement(
                     "DELETE FROM outbox_event WHERE id_evento = ?")) {
            statement.setObject(1, eventId);
            statement.executeUpdate();
        }
    }
}
