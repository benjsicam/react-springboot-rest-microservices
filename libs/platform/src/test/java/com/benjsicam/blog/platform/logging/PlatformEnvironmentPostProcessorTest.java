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
    void exportsNoSpansWithoutAnEndpointAndKeepsEveryTrace() {
        StandardEnvironment environment = environment(Map.of());

        processor.postProcessEnvironment(environment, application());

        assertThat(environment.getProperty("management.tracing.export.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("management.tracing.enabled")).isNull();
        assertThat(environment.getProperty("management.opentelemetry.tracing.sampler"))
                .isEqualTo("parent-based-always-on");
        assertThat(environment.getProperty("management.tracing.sampling.probability"))
                .isEqualTo("1.0");
    }

    @Test
    void readsOpenTelemetrysStandardVariables() {
        StandardEnvironment environment =
                environment(
                        Map.of(
                                "OTEL_EXPORTER_OTLP_ENDPOINT", "http://otel-collector:4318/",
                                "OTEL_TRACES_SAMPLER", "parentbased_traceidratio",
                                "OTEL_TRACES_SAMPLER_ARG", "0.25"));

        processor.postProcessEnvironment(environment, application());

        assertThat(environment.getProperty("management.opentelemetry.tracing.export.otlp.endpoint"))
                .isEqualTo("http://otel-collector:4318/v1/traces");
        assertThat(environment.getProperty("management.tracing.export.enabled")).isNull();
        assertThat(environment.getProperty("management.opentelemetry.tracing.sampler"))
                .isEqualTo("parent-based-trace-id-ratio");
        assertThat(environment.getProperty("management.tracing.sampling.probability"))
                .isEqualTo("0.25");
    }

    @Test
    void sendsSpansOverGrpcOrToTheTracesEndpointWhenAsked() {
        StandardEnvironment grpc =
                environment(
                        Map.of(
                                "OTEL_EXPORTER_OTLP_ENDPOINT", "http://otel-collector:4317",
                                "OTEL_EXPORTER_OTLP_PROTOCOL", "grpc"));
        StandardEnvironment traces =
                environment(
                        Map.of(
                                "OTEL_EXPORTER_OTLP_ENDPOINT", "http://ignored:4318",
                                "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT", "http://traces:4318/spans"));

        processor.postProcessEnvironment(grpc, application());
        processor.postProcessEnvironment(traces, application());

        assertThat(grpc.getProperty("management.opentelemetry.tracing.export.otlp.endpoint"))
                .isEqualTo("http://otel-collector:4317");
        assertThat(grpc.getProperty("management.opentelemetry.tracing.export.otlp.transport"))
                .isEqualTo("grpc");
        assertThat(traces.getProperty("management.opentelemetry.tracing.export.otlp.endpoint"))
                .isEqualTo("http://traces:4318/spans");
    }

    @Test
    void keepsSpringBootsOwnEndpoint() {
        StandardEnvironment environment =
                environment(
                        Map.of(
                                "management.opentelemetry.tracing.export.otlp.endpoint",
                                "http://collector:4318/v1/traces"));

        processor.postProcessEnvironment(environment, application());

        assertThat(environment.getProperty("management.tracing.export.enabled")).isNull();
    }

    @Test
    void turnsTracingOffWhenTheSdkIsDisabled() {
        StandardEnvironment environment = environment(Map.of("OTEL_SDK_DISABLED", "TRUE"));

        processor.postProcessEnvironment(environment, application());

        assertThat(environment.getProperty("management.tracing.enabled")).isEqualTo("false");
    }

    @Test
    void mapsTheStandardSamplersToSpringBootsOwn() {
        assertThat(PlatformEnvironmentPostProcessor.toSampler("always_on")).isEqualTo("always-on");
        assertThat(PlatformEnvironmentPostProcessor.toSampler("ALWAYS_OFF"))
                .isEqualTo("always-off");
        assertThat(PlatformEnvironmentPostProcessor.toSampler("traceidratio"))
                .isEqualTo("trace-id-ratio");
        assertThat(PlatformEnvironmentPostProcessor.toSampler("parentbased_always_on"))
                .isEqualTo("parent-based-always-on");
        assertThat(PlatformEnvironmentPostProcessor.toSampler("parentbased_always_off"))
                .isEqualTo("parent-based-always-off");
        assertThat(PlatformEnvironmentPostProcessor.toSampler("parentbased_traceidratio"))
                .isEqualTo("parent-based-trace-id-ratio");
        assertThat(PlatformEnvironmentPostProcessor.toSampler("jaeger_remote"))
                .isEqualTo("parent-based-always-on");
    }

    @Test
    void keepsEveryTraceUnlessTheRatioIsANumberFromZeroToOne() {
        assertThat(PlatformEnvironmentPostProcessor.samplerRatio(null)).isEqualTo("1.0");
        assertThat(PlatformEnvironmentPostProcessor.samplerRatio("0")).isEqualTo("0.0");
        assertThat(PlatformEnvironmentPostProcessor.samplerRatio("0.5")).isEqualTo("0.5");
        assertThat(PlatformEnvironmentPostProcessor.samplerRatio("1.5")).isEqualTo("1.0");
        assertThat(PlatformEnvironmentPostProcessor.samplerRatio("-1")).isEqualTo("1.0");
        assertThat(PlatformEnvironmentPostProcessor.samplerRatio("half")).isEqualTo("1.0");
    }

    @Test
    void mapsLogLevelsThatSpringBootDoesNotHave() {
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
