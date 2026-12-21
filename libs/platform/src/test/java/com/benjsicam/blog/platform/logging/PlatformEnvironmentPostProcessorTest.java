package com.benjsicam.blog.platform.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class PlatformEnvironmentPostProcessorTest {

    private final PlatformEnvironmentPostProcessor processor =
            new PlatformEnvironmentPostProcessor();

    @Test
    void logsJsonByDefault() {
        StandardEnvironment environment = environment(Map.of());

        processor.postProcessEnvironment(environment, application());

        assertThat(environment.getProperty("logging.structured.format.console")).isEqualTo("ecs");
        assertThat(environment.getProperty("logging.level.root")).isNull();
        assertThat(environment.getProperty("spring.threads.virtual.enabled")).isEqualTo("true");
        assertThat(environment.getProperty("spring.grpc.server.health.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("spring.grpc.server.address")).isEqualTo("0.0.0.0");
        assertThat(environment.getProperty("spring.grpc.server.port")).isEqualTo("50051");
        assertThat(
                        environment.getProperty(
                                "management.opentelemetry.resource-attributes.service.namespace"))
                .isEqualTo(PlatformEnvironmentPostProcessor.SERVICE_NAMESPACE);
        assertThat(
                        environment.getProperty(
                                "management.opentelemetry.resource-attributes.service.version"))
                .isEqualTo("unknown");
        assertThat(
                        environment.getProperty(
                                "management.opentelemetry.resource-attributes.deployment.environment.name"))
                .isEqualTo("development");
    }

    @Test
    void readsTheServicesEnvironmentVariables() {
        StandardEnvironment environment =
                environment(
                        Map.of(
                                "LOG_FORMAT", "pretty",
                                "LOG_LEVEL", "WARN",
                                "SERVICE_VERSION", "abc123",
                                "DEPLOYMENT_ENVIRONMENT", "staging",
                                "GRPC_PORT", " 6000 "));

        processor.postProcessEnvironment(environment, application());

        assertThat(environment.getProperty("logging.structured.format.console")).isNull();
        assertThat(environment.getProperty("logging.level.root")).isEqualTo("warn");
        assertThat(environment.getProperty("spring.grpc.server.port")).isEqualTo("6000");
        assertThat(
                        environment.getProperty(
                                "management.opentelemetry.resource-attributes.service.version"))
                .isEqualTo("abc123");
        assertThat(
                        environment.getProperty(
                                "management.opentelemetry.resource-attributes.deployment.environment.name"))
                .isEqualTo("staging");
    }

    @Test
    void namesTheEnvironmentAfterTheActiveProfile() {
        StandardEnvironment environment = environment(Map.of());
        environment.setActiveProfiles("production");

        processor.postProcessEnvironment(environment, application());

        assertThat(
                        environment.getProperty(
                                "management.opentelemetry.resource-attributes.deployment.environment.name"))
                .isEqualTo("production");
    }

    @Test
    void neverOverridesTheServicesOwnSettings() {
        StandardEnvironment environment =
                environment(Map.of("spring.threads.virtual.enabled", "false"));

        processor.postProcessEnvironment(environment, application());

        assertThat(environment.getProperty("spring.threads.virtual.enabled")).isEqualTo("false");
    }

    @Test
    void mapsPinoLogLevels() {
        assertThat(PlatformEnvironmentPostProcessor.toLogLevel("silent")).isEqualTo("off");
        assertThat(PlatformEnvironmentPostProcessor.toLogLevel(" Fatal ")).isEqualTo("error");
        assertThat(PlatformEnvironmentPostProcessor.toLogLevel("debug")).isEqualTo("debug");
    }

    private static SpringApplication application() {
        SpringApplication application = new SpringApplication();
        application.setMainApplicationClass(PlatformEnvironmentPostProcessorTest.class);
        return application;
    }

    private static StandardEnvironment environment(Map<String, Object> properties) {
        StandardEnvironment environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addFirst(new MapPropertySource("test", properties));
        return environment;
    }
}
