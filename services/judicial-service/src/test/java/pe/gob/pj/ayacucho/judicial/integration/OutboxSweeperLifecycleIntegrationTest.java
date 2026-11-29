package pe.gob.pj.ayacucho.judicial.integration;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextClosedEvent;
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
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxSweeperService;
import org.springframework.aop.framework.ProxyFactory;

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
import java.util.concurrent.atomic.AtomicReference;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.io.InterruptedIOException;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class OutboxSweeperLifecycleIntegrationTest {

    private static final Duration GUARD_TIMEOUT = Duration.ofSeconds(30);
    private static final String APPLICATION_NAME = "postvalidation-sweeper";
    private static final InvocationProbe INVOCATION = new InvocationProbe();
    private static final StringBuilder POSTGRES_LOG_BUFFER = new StringBuilder();
    private static final AtomicBoolean CAPTURE_SWEEPER_SQL = new AtomicBoolean();
    private static final AtomicBoolean LOCK_WAIT_SEEN = new AtomicBoolean();
    private static final AtomicReference<String> LOCK_WAIT_EVIDENCE = new AtomicReference<>();
    private static final WaitingConsumer POSTGRES_LOGS = new WaitingConsumer();

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_sweeper_lifecycle")
            .withUsername("judicial_admin")
            .withPassword("judicial_admin_pass")
            .withCommand("postgres", "-c", "log_statement=all", "-c", "log_min_duration_statement=0",
                    "-c", "log_lock_waits=on", "-c", "log_line_prefix=%a %p ")
            .withLogConsumer(POSTGRES_LOGS);

    @Test
    void observesInitialScheduledSweepAndDefaultContextShutdown() throws Exception {
        INVOCATION.reset();
        CAPTURE_SWEEPER_SQL.set(false);
        LOCK_WAIT_SEEN.set(false);
        LOCK_WAIT_EVIDENCE.set(null);
        createRuntimeRole();
        UUID eventId = UUID.randomUUID();

        try (ConfigurableApplicationContext migrationContext = startApplication(false)) {
            assertThat(migrationContext.getBean(TaskScheduler.class)).isInstanceOf(ThreadPoolTaskScheduler.class);
            assertThat(migrationContext.isActive()).isTrue();
        }

        insertExpiredLease(eventId);
        String outboxRelationOid = readOutboxRelationOid();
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
            CountDownLatch contextCloseEvent = new CountDownLatch(1);
            activeContext.addApplicationListener(event -> {
                if (event instanceof ContextClosedEvent closedEvent
                        && closedEvent.getApplicationContext() == activeContext) {
                    contextCloseEvent.countDown();
                }
            });
            assertThat(activeContext.getBean(OutboxSweeperScheduler.class)).isNotNull();
            TaskScheduler taskScheduler = activeContext.getBean(TaskScheduler.class);
            assertThat(taskScheduler).isInstanceOf(ThreadPoolTaskScheduler.class);
            ThreadPoolTaskScheduler scheduler = (ThreadPoolTaskScheduler) taskScheduler;
            HikariDataSource hikari = activeContext.getBean(DataSource.class).unwrap(HikariDataSource.class);
            long scheduledTasks = activeContext.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                    .mapToLong(holder -> holder.getScheduledTasks().size()).sum();
            assertThat(scheduledTasks).as("publisher and sweeper registrations in the real application context")
                    .isGreaterThanOrEqualTo(2);

            try {
                POSTGRES_LOGS.waitUntil(frame -> isSweeperLockWait(frame, outboxRelationOid),
                        (int) GUARD_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.TimeoutException timeout) {
                String captured;
                synchronized (POSTGRES_LOG_BUFFER) {
                    captured = POSTGRES_LOG_BUFFER.toString();
                }
                throw new AssertionError("Timed out matching the sweeper's PostgreSQL relation lock wait. Captured frames: " + captured,
                        timeout);
            }
            assertThat(LOCK_WAIT_SEEN.get())
                    .as("PostgreSQL reports this app's backend waiting for RowShareLock on outbox_event")
                    .isTrue();

            var closeFuture = closer.submit(() -> {
                activeContext.close();
            });
            assertThat(contextCloseEvent.await(GUARD_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS))
                    .as("Spring publishes ContextClosedEvent while the sweeper query remains blocked")
                    .isTrue();

            lockConnection.commit();
            closeFuture.get(GUARD_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            assertThat(INVOCATION.finished.await(GUARD_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS))
                    .as("the scheduled Java invocation records its outcome independently of context.close()")
                    .isTrue();

            boolean schedulerTerminated = scheduler.getScheduledThreadPoolExecutor()
                    .awaitTermination(GUARD_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            assertThat(scheduler.isRunning()).as("scheduler lifecycle state after context close").isFalse();
            assertThat(schedulerTerminated).as("scheduler executor has terminated").isTrue();
            assertThat(hikari.isClosed()).as("Hikari datasource is closed").isTrue();

            String finalState = readPublicationState(eventId);
            assertThat(LOCK_WAIT_SEEN.get()).as("PostgreSQL observed the sweeper's specific relation lock wait").isTrue();
            assertThat(LOCK_WAIT_EVIDENCE.get()).contains(APPLICATION_NAME,
                    "still waiting for RowShareLock on relation " + outboxRelationOid);
            assertThat(INVOCATION.entered.getCount()).as("scheduler entered the proxied sweeper service").isZero();
            assertThat(INVOCATION.threadName.get()).as("invocation ran on the Spring scheduler thread")
                    .startsWith("scheduling-");
            InvocationOutcome outcome = INVOCATION.outcome.get();
            assertThat(outcome).as("recorded outcome of the scheduled Java invocation").isNotNull();
            assertThat(finalState).as("independent JDBC connection observes persisted database state")
                    .isIn("PENDIENTE", "EN_PROCESO");
            if (outcome == InvocationOutcome.RETURNED_NORMALLY) {
                assertThat(INVOCATION.returnValue.get()).isNotNull();
                assertThat(finalState).isEqualTo("PENDIENTE");
            } else {
                assertThat(INVOCATION.failure.get()).isNotNull();
            }
            System.out.printf("POSTVALIDATION-12 lifecycle outcome=%s thread=%s interruptedAtExit=%s returnValue=%s failure=%s postgresState=%s schedulerTerminated=%s hikariClosed=%s%n",
                    outcome, INVOCATION.threadName.get(), INVOCATION.interruptedAtExit.get(),
                    INVOCATION.returnValue.get(),
                    INVOCATION.failure.get() == null ? "none" : INVOCATION.failure.get().getClass().getName(),
                    finalState, schedulerTerminated, hikari.isClosed());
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
                Map.entry("spring.datasource.url", applicationJdbcUrl()),
                Map.entry("spring.datasource.username", POSTGRES.getUsername()),
                Map.entry("spring.datasource.password", POSTGRES.getPassword()),
                Map.entry("spring.flyway.url", applicationJdbcUrl()),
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
                .sources(LifecycleProbeConfiguration.class)
                .web(WebApplicationType.NONE)
                .profiles("postgres")
                .run(arguments);
    }

    private static boolean isSweeperLockWait(OutputFrame frame, String relationOid) {
        if (!CAPTURE_SWEEPER_SQL.get()) return false;
        String line = frame.getUtf8String();
        synchronized (POSTGRES_LOG_BUFFER) {
            POSTGRES_LOG_BUFFER.append(line).append('\n');
        }
        String normalized = line.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        boolean lockWait = normalized.contains(APPLICATION_NAME)
                && normalized.contains("still waiting for rowsharelock on relation " + relationOid + " of database ");
        if (lockWait) {
            LOCK_WAIT_EVIDENCE.set(line.trim());
            LOCK_WAIT_SEEN.set(true);
            CAPTURE_SWEEPER_SQL.set(false);
        }
        return lockWait;
    }

    private static String applicationJdbcUrl() {
        return POSTGRES.getJdbcUrl() + "&ApplicationName=" + APPLICATION_NAME;
    }

    private static String readOutboxRelationOid() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement();
             var result = statement.executeQuery("SELECT 'public.outbox_event'::regclass::oid")) {
            if (!result.next()) throw new AssertionError("outbox_event relation OID was not returned");
            return result.getString(1);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class LifecycleProbeConfiguration {
        @Bean
        static BeanPostProcessor sweeperInvocationProbe() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (!(bean instanceof OutboxSweeperService)) return bean;
                    ProxyFactory factory = new ProxyFactory(bean);
                    factory.setProxyTargetClass(true);
                    factory.addAdvice((MethodInterceptor) invocation -> {
                        if (!"barrerLeasesExpirados".equals(invocation.getMethod().getName())) {
                            return invocation.proceed();
                        }
                        INVOCATION.entered.countDown();
                        INVOCATION.threadName.set(Thread.currentThread().getName());
                        synchronized (POSTGRES_LOG_BUFFER) {
                            POSTGRES_LOG_BUFFER.setLength(0);
                        }
                        CAPTURE_SWEEPER_SQL.set(true);
                        try {
                            Object result = invocation.proceed();
                            INVOCATION.returnValue.set((Integer) result);
                            INVOCATION.outcome.set(InvocationOutcome.RETURNED_NORMALLY);
                            return result;
                        } catch (Throwable failure) {
                            INVOCATION.failure.set(failure);
                            boolean interrupted = Thread.currentThread().isInterrupted()
                                    || hasInterruptionCause(failure);
                            INVOCATION.interruptedAtExit.set(Thread.currentThread().isInterrupted());
                            INVOCATION.outcome.set(interrupted
                                    ? InvocationOutcome.INTERRUPTED
                                    : InvocationOutcome.EXCEPTION);
                            throw failure;
                        } finally {
                            INVOCATION.finished.countDown();
                        }
                    });
                    return factory.getProxy(bean.getClass().getClassLoader());
                }
            };
        }
    }

    private static boolean hasInterruptionCause(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedException || cause instanceof InterruptedIOException
                    || cause instanceof CancellationException) return true;
        }
        return false;
    }

    private enum InvocationOutcome { RETURNED_NORMALLY, EXCEPTION, INTERRUPTED }

    private static final class InvocationProbe {
        private volatile CountDownLatch entered = new CountDownLatch(1);
        private volatile CountDownLatch finished = new CountDownLatch(1);
        private final AtomicReference<InvocationOutcome> outcome = new AtomicReference<>();
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private final AtomicReference<Integer> returnValue = new AtomicReference<>();
        private final AtomicReference<String> threadName = new AtomicReference<>();
        private final AtomicBoolean interruptedAtExit = new AtomicBoolean();

        private void reset() {
            entered = new CountDownLatch(1);
            finished = new CountDownLatch(1);
            outcome.set(null);
            failure.set(null);
            returnValue.set(null);
            threadName.set(null);
            interruptedAtExit.set(false);
        }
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
