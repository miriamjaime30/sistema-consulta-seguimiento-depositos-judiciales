package pe.gob.pj.ayacucho.judicial.integration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.aop.support.AopUtils;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.judicial.JudicialServiceApplication;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxSweeperService;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class OutboxSweeperTransactionIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_sweeper_transactions")
            .withUsername("judicial_admin")
            .withPassword("judicial_admin_pass");

    @Test
    void sweeperCommitSurvivesOuterRollbackOnSameThread() throws Exception {
        createRuntimeRole();
        UUID leaseEventId = UUID.randomUUID();
        UUID outerOnlyEventId = UUID.randomUUID();
        try (ConfigurableApplicationContext context = startApplication()) {
            OutboxSweeperService sweeper = context.getBean(OutboxSweeperService.class);
            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            TransactionTemplate outer = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            outer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
            assertThat(AopUtils.isAopProxy(sweeper)).as("service call must traverse Spring's transactional proxy").isTrue();
            insertExpiredLease(jdbc, leaseEventId);

            assertThatThrownBy(() -> outer.execute(status -> {
                insertPendingEvent(jdbc, outerOnlyEventId);
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();

                sweeper.barrerLeasesExpirados();

                assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                        .as("outer transaction is resumed after the proxied REQUIRES_NEW call")
                        .isTrue();
                throw new RollBackOuterTransaction();
            })).isInstanceOf(RollBackOuterTransaction.class);

            assertThat(readState(jdbc, leaseEventId)).isEqualTo("PENDIENTE");
            assertThat(count(jdbc, outerOnlyEventId)).isZero();
        } finally {
            deleteOwnedEvents(leaseEventId, outerOnlyEventId);
        }
    }

    @Test
    void databaseFailureRollsBackTheSweeperTransaction() throws Exception {
        createRuntimeRole();
        UUID eventId = UUID.randomUUID();
        String triggerName = "test_sweeper_fail_" + eventId.toString().replace("-", "");
        String functionName = triggerName + "_fn";
        boolean functionCreated = false;
        boolean triggerCreated = false;
        try (ConfigurableApplicationContext context = startApplication()) {
            OutboxSweeperService sweeper = context.getBean(OutboxSweeperService.class);
            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            assertThat(AopUtils.isAopProxy(sweeper)).isTrue();
            insertExpiredLease(jdbc, eventId);

            jdbc.execute("CREATE FUNCTION " + functionName + "() RETURNS trigger LANGUAGE plpgsql AS $$ "
                    + "BEGIN IF NEW.id_evento = '" + eventId + "'::uuid THEN "
                    + "RAISE EXCEPTION 'POSTVALIDATION-10 test-only update failure'; END IF; "
                    + "RETURN NEW; END $$");
            functionCreated = true;
            jdbc.execute("CREATE TRIGGER " + triggerName + " BEFORE UPDATE ON outbox_event "
                    + "FOR EACH ROW EXECUTE FUNCTION " + functionName + "()");
            triggerCreated = true;

            assertThatThrownBy(sweeper::barrerLeasesExpirados)
                    .as("the forced PostgreSQL update failure escapes the business method")
                    .isInstanceOf(RuntimeException.class);

            assertThat(readState(jdbc, eventId)).isEqualTo("EN_PROCESO");
            assertThat(readRetries(jdbc, eventId)).isZero();
        } finally {
            try (Connection cleanup = DriverManager.getConnection(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                 Statement statement = cleanup.createStatement()) {
                if (triggerCreated) statement.execute("DROP TRIGGER IF EXISTS " + triggerName + " ON outbox_event");
                if (functionCreated) statement.execute("DROP FUNCTION IF EXISTS " + functionName + "()");
                try (PreparedStatement delete = cleanup.prepareStatement(
                        "DELETE FROM outbox_event WHERE id_evento = ?")) {
                    delete.setObject(1, eventId);
                    delete.executeUpdate();
                }
            }
        }
    }

    private static ConfigurableApplicationContext startApplication() {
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
                Map.entry("app.outbox.sweeper.enabled", "false")
        );
        return new SpringApplicationBuilder(JudicialServiceApplication.class)
                .web(WebApplicationType.NONE)
                .properties(properties)
                .profiles("postgres")
                .run(toArguments(properties));
    }

    private static String[] toArguments(Map<String, Object> properties) {
        return properties.entrySet().stream()
                .map(entry -> "--" + entry.getKey() + "=" + entry.getValue())
                .toArray(String[]::new);
    }

    private static void createRuntimeRole() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("DO $$ BEGIN IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'judicial_app') THEN CREATE ROLE judicial_app NOLOGIN; END IF; END $$");
        }
    }

    private static void insertExpiredLease(JdbcTemplate jdbc, UUID eventId) {
        jdbc.update("""
                INSERT INTO outbox_event (
                    id_evento, tipo_evento, agregado_tipo, agregado_id, payload,
                    estado_publicacion, reintentos, max_reintentos, proximo_intento_en,
                    bloqueado_hasta, token_lease, reservado_por
                ) VALUES (?, 'TEST_SWEEPER', 'test', ?, '{}'::jsonb,
                          'EN_PROCESO', 0, 5, NULL, ?, ?, 'postvalidation-10')
                """, eventId, eventId.toString(), Timestamp.from(Instant.now().minusSeconds(60)), UUID.randomUUID());
    }

    private static void insertPendingEvent(JdbcTemplate jdbc, UUID eventId) {
        jdbc.update("""
                INSERT INTO outbox_event (
                    id_evento, tipo_evento, agregado_tipo, agregado_id, payload,
                    estado_publicacion, proximo_intento_en
                ) VALUES (?, 'TEST_OUTER', 'test', ?, '{}'::jsonb, 'PENDIENTE', CURRENT_TIMESTAMP)
                """, eventId, eventId.toString());
    }

    private static String readState(JdbcTemplate jdbc, UUID eventId) {
        return jdbc.queryForObject("SELECT estado_publicacion FROM outbox_event WHERE id_evento = ?",
                String.class, eventId);
    }

    private static int readRetries(JdbcTemplate jdbc, UUID eventId) {
        return jdbc.queryForObject("SELECT reintentos FROM outbox_event WHERE id_evento = ?",
                Integer.class, eventId);
    }

    private static int count(JdbcTemplate jdbc, UUID eventId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE id_evento = ?",
                Integer.class, eventId);
    }

    private static void deleteOwnedEvents(UUID... ids) throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM outbox_event WHERE id_evento = ?")) {
                for (UUID id : ids) {
                    statement.setObject(1, id);
                    statement.executeUpdate();
                }
            }
        }
    }

    private static final class RollBackOuterTransaction extends RuntimeException {
    }
}
