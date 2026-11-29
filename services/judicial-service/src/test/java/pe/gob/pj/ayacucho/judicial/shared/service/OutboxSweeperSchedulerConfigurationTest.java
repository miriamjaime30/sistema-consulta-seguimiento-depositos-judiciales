package pe.gob.pj.ayacucho.judicial.shared.service;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.config.ScheduledTaskHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class OutboxSweeperSchedulerConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(SchedulingTestConfiguration.class)
            .withInitializer(context -> context.getBeanFactory().registerSingleton(
                    "outboxSweeperService", mock(OutboxSweeperService.class)));

    @Test
    void registersSchedulerWhenEnabled() {
        contextRunner.withPropertyValues("app.outbox.sweeper.enabled=true").run(context -> {
            assertThat(context).hasSingleBean(OutboxSweeperService.class);
            assertThat(context).hasSingleBean(OutboxSweeperScheduler.class);
            assertThat(scheduledTaskCount(context)).isEqualTo(1);
        });
    }

    @Test
    void registersSchedulerByDefaultWhenPropertyIsMissing() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(OutboxSweeperService.class);
            assertThat(context).hasSingleBean(OutboxSweeperScheduler.class);
            assertThat(scheduledTaskCount(context)).isEqualTo(1);
        });
    }

    @Test
    void keepsBusinessServiceButDoesNotRegisterScheduledTaskWhenDisabled() {
        contextRunner.withPropertyValues("app.outbox.sweeper.enabled=false").run(context -> {
            assertThat(context).hasSingleBean(OutboxSweeperService.class);
            assertThat(context).doesNotHaveBean(OutboxSweeperScheduler.class);
            assertThat(scheduledTaskCount(context)).isZero();
        });
    }

    private long scheduledTaskCount(
            org.springframework.context.ConfigurableApplicationContext context) {
        return context.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                .mapToLong(holder -> holder.getScheduledTasks().size())
                .sum();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @Import(OutboxSweeperScheduler.class)
    static class SchedulingTestConfiguration {
    }
}
