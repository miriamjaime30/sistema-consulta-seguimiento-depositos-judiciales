package pe.gob.pj.ayacucho.reports.infrastructure.amqp;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.amqp.RabbitAutoConfiguration;
import org.springframework.boot.autoconfigure.amqp.RabbitProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("RabbitMQ Configuration & Properties Homologation Tests (reports-service)")
class RabbitMqConfigurationPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withAllowBeanDefinitionOverriding(true)
            .withConfiguration(AutoConfigurations.of(RabbitAutoConfiguration.class))
            .withUserConfiguration(RabbitMqConfiguration.class)
            .withPropertyValues("RABBITMQ_PASSWORD=rabbit_dev_pass")
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    @DisplayName("1. Credenciales de prueba explícitas utilizan rabbit_dev y NUNCA guest")
    void testProperties_usesCanonicalRabbitDev_andNeverGuest() {
        contextRunner.run(context -> {
            RabbitProperties properties = context.getBean(RabbitProperties.class);

            assertThat(properties.determineHost()).isEqualTo("127.0.0.1");
            assertThat(properties.determinePort()).isEqualTo(5672);
            assertThat(properties.determineVirtualHost()).isEqualTo("/");
            assertThat(properties.determineUsername()).isEqualTo("rabbit_dev");
            assertThat(properties.determinePassword()).isEqualTo("rabbit_dev_pass");

            // Garantía estricta contra fallback a guest
            assertThat(properties.determineUsername()).isNotEqualTo("guest");
            assertThat(properties.determinePassword()).isNotEqualTo("guest");
        });
    }

    @Test
    @DisplayName("2. Correspondencia con variable canónica RABBITMQ_USER (definida en Compose)")
    void canonicalUserResolution_whenRabbitMqUserProvided() {
        contextRunner
                .withPropertyValues("RABBITMQ_USER=custom_rabbit_user")
                .run(context -> {
                    RabbitProperties properties = context.getBean(RabbitProperties.class);
                    assertThat(properties.determineUsername()).isEqualTo("custom_rabbit_user");
                });
    }

    @Test
    @DisplayName("3. Retrocompatibilidad con variable alternativa RABBITMQ_USERNAME")
    void legacyUserResolution_whenOnlyRabbitMqUsernameProvided() {
        contextRunner
                .withPropertyValues("RABBITMQ_USERNAME=legacy_rabbit_user")
                .run(context -> {
                    RabbitProperties properties = context.getBean(RabbitProperties.class);
                    assertThat(properties.determineUsername()).isEqualTo("legacy_rabbit_user");
                });
    }

    @Test
    @DisplayName("4. Precedencia de RABBITMQ_USER sobre RABBITMQ_USERNAME si ambas son provistas")
    void precedenceOfCanonicalOverLegacyUser() {
        contextRunner
                .withPropertyValues(
                        "RABBITMQ_USER=canonical_user",
                        "RABBITMQ_USERNAME=legacy_user"
                )
                .run(context -> {
                    RabbitProperties properties = context.getBean(RabbitProperties.class);
                    assertThat(properties.determineUsername()).isEqualTo("canonical_user");
                });
    }

    @Test
    @DisplayName("5. Resolución de password personalizado sin exponer secretos")
    void customPasswordResolution() {
        contextRunner
                .withPropertyValues("RABBITMQ_PASSWORD=super_secure_pass_123")
                .run(context -> {
                    RabbitProperties properties = context.getBean(RabbitProperties.class);
                    assertThat(properties.determinePassword()).isEqualTo("super_secure_pass_123");
                });
    }

    @Test
    @DisplayName("6. Confirmación de que los workers y consumidores permanecen deshabilitados por defecto")
    void workersRemainDisabledByDefault() {
        contextRunner.run(context -> {
            String listenerEnabled = context.getEnvironment().getProperty("app.rabbitmq.listener.enabled");
            String listenerAutoStartup = context.getEnvironment().getProperty("spring.rabbitmq.listener.simple.auto-startup");
            String sweeperEnabled = context.getEnvironment().getProperty("app.inbox.sweeper.enabled");
            String dlqPublisherEnabled = context.getEnvironment().getProperty("app.inbox.dlq-publisher.enabled");

            assertThat(listenerEnabled).isEqualTo("false");
            assertThat(listenerAutoStartup).isEqualTo("false");
            assertThat(sweeperEnabled).isEqualTo("false");
            assertThat(dlqPublisherEnabled).isEqualTo("false");
        });
    }

    @Test
    @DisplayName("7. Topología durable declarada en RabbitMqConfiguration es consistente con el broker")
    void topologyBeansConsistency() {
        contextRunner.run(context -> {
            assertThat(context).hasBean("judicialEventsExchange");
            assertThat(context).hasBean("expedienteEventQueue");
            assertThat(context).hasBean("expedienteEventBinding");
            assertThat(context).hasBean("judicialDlqExchange");
            assertThat(context).hasBean("expedienteDlq");
            assertThat(context).hasBean("expedienteDlqBinding");
            assertThat(context).hasBean("jsonMessageConverter");
            assertThat(context).hasBean("rabbitListenerContainerFactory");
            assertThat(context).hasBean("rabbitTemplate");
        });
    }
}
