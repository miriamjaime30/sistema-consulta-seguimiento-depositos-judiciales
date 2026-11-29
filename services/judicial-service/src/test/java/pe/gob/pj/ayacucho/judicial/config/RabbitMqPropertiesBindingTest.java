package pe.gob.pj.ayacucho.judicial.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.amqp.RabbitAutoConfiguration;
import org.springframework.boot.autoconfigure.amqp.RabbitProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;

import java.io.File;
import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("RabbitMQ Configuration & Properties Homologation Tests (judicial-service)")
class RabbitMqPropertiesBindingTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withPropertyValues(
                    "spring.config.location=optional:file:./src/main/resources/application.yml,optional:file:./services/judicial-service/src/main/resources/application.yml",
                    "RABBITMQ_PASSWORD=rabbit_dev_pass",
                    "spring.main.allow-bean-definition-overriding=true"
            )
            .withAllowBeanDefinitionOverriding(true)
            .withConfiguration(AutoConfigurations.of(RabbitAutoConfiguration.class))
            .withUserConfiguration(RabbitMqConfig.class)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    private PropertySource<?> loadApplicationYamlProperties() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        File yamlFile = new File("src/main/resources/application.yml");
        if (!yamlFile.exists()) {
            yamlFile = new File("services/judicial-service/src/main/resources/application.yml");
        }
        List<PropertySource<?>> sources = loader.load("application.yml", new FileSystemResource(yamlFile));
        assertThat(sources).isNotEmpty();
        return sources.get(0);
    }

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
                .withPropertyValues("RABBITMQ_USER=custom_judicial_user")
                .run(context -> {
                    RabbitProperties properties = context.getBean(RabbitProperties.class);
                    assertThat(properties.determineUsername()).isEqualTo("custom_judicial_user");
                });
    }

    @Test
    @DisplayName("3. Retrocompatibilidad con variable alternativa RABBITMQ_USERNAME")
    void legacyUserResolution_whenOnlyRabbitMqUsernameProvided() {
        contextRunner
                .withPropertyValues("RABBITMQ_USERNAME=legacy_judicial_user")
                .run(context -> {
                    RabbitProperties properties = context.getBean(RabbitProperties.class);
                    assertThat(properties.determineUsername()).isEqualTo("legacy_judicial_user");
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
    @DisplayName("5. Resolución de password y vhost personalizados sin exponer secretos")
    void customPasswordAndVhostResolution() {
        contextRunner
                .withPropertyValues(
                        "RABBITMQ_PASSWORD=super_secure_pass_judicial",
                        "RABBITMQ_VHOST=/ayacucho_vhost"
                )
                .run(context -> {
                    RabbitProperties properties = context.getBean(RabbitProperties.class);
                    assertThat(properties.determinePassword()).isEqualTo("super_secure_pass_judicial");
                    assertThat(properties.determineVirtualHost()).isEqualTo("/ayacucho_vhost");
                });
    }

    @Test
    @DisplayName("6. Verificación de configuración en application.yml homologada con Compose")
    void verifyApplicationYamlStructure() throws IOException {
        PropertySource<?> yaml = loadApplicationYamlProperties();

        Object usernameProp = yaml.getProperty("spring.rabbitmq.username");
        Object passwordProp = yaml.getProperty("spring.rabbitmq.password");
        Object hostProp = yaml.getProperty("spring.rabbitmq.host");
        Object portProp = yaml.getProperty("spring.rabbitmq.port");
        Object vhostProp = yaml.getProperty("spring.rabbitmq.virtual-host");

        assertThat(usernameProp.toString()).contains("RABBITMQ_USER");
        assertThat(passwordProp.toString()).contains("RABBITMQ_PASSWORD");
        assertThat(hostProp.toString()).contains("RABBITMQ_HOST");
        assertThat(portProp.toString()).contains("RABBITMQ_PORT");
        assertThat(vhostProp.toString()).contains("RABBITMQ_VHOST");
    }
}
