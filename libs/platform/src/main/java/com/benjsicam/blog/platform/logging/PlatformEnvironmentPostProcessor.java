package com.benjsicam.blog.platform.logging;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;

/**
 * The defaults every service of the blog shares, which its own configuration and the environment
 * can override, and the environment variables the services have always read:
 *
 * <ul>
 *   <li>{@code LOG_FORMAT}: {@code json} (the default), one JSON object per line on stdout (Elastic
 *       Common Schema), or {@code pretty} for a terminal.
 *   <li>{@code LOG_LEVEL}: {@code trace}, {@code debug}, {@code info} (the default), {@code warn},
 *       {@code error}, {@code fatal} or {@code silent}.
 *   <li>{@code GRPC_HOST} and {@code GRPC_PORT}: where a microservice serves gRPC ({@code
 *       0.0.0.0:50051} by default).
 *   <li>{@code SERVICE_VERSION} and {@code DEPLOYMENT_ENVIRONMENT}: the {@code service.version} and
 *       {@code deployment.environment.name} of the spans.
 *   <li>OpenTelemetry's standard {@code OTEL_*} tracing variables, which Spring Boot does not read
 *       itself (see {@link #tracing}).
 * </ul>
 */
public class PlatformEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /** The name of the property source this adds, last, so that anything else wins over it. */
    public static final String PROPERTY_SOURCE_NAME = "blogPlatformDefaults";

    /**
     * The service.namespace of every service of the application, which groups them in a trace
     * viewer.
     */
    public static final String SERVICE_NAMESPACE = "react-springboot-rest-microservices";

    private static final String RESOURCE_ATTRIBUTES =
            "management.opentelemetry.resource-attributes.";

    @Override
    public void postProcessEnvironment(
            ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> defaults = new HashMap<>();

        // The services serve on virtual threads: they block on
        // databases and other services while they serve
        defaults.put("spring.threads.virtual.enabled", "true");
        // The microservices answer grpc.health.v1 themselves (see GrpcHealthService)
        defaults.put("spring.grpc.server.health.enabled", "false");
        defaults.put("spring.main.banner-mode", "off");
        defaults.put("spring.grpc.server.address", text(environment, "GRPC_HOST", "0.0.0.0"));
        defaults.put("spring.grpc.server.port", text(environment, "GRPC_PORT", "50051"));

        String format =
                environment.getProperty("LOG_FORMAT", "json").trim().toLowerCase(Locale.ROOT);
        if (!"pretty".equals(format)) {
            defaults.put("logging.structured.format.console", "ecs");
        }
        String level = environment.getProperty("LOG_LEVEL");
        if (StringUtils.hasText(level)) {
            defaults.put("logging.level.root", toLogLevel(level));
        }

        tracing(environment, defaults);
        // Only spans go over OTLP: logs go to stdout, and no metrics are pushed (the collector
        // takes traces only)
        defaults.put("management.otlp.metrics.export.enabled", "false");
        defaults.put("management.logging.export.otlp.enabled", "false");
        defaults.put(RESOURCE_ATTRIBUTES + "service.namespace", SERVICE_NAMESPACE);
        defaults.put(
                RESOURCE_ATTRIBUTES + "service.version", serviceVersion(environment, application));
        defaults.put(
                RESOURCE_ATTRIBUTES + "deployment.environment.name",
                deploymentEnvironment(environment));

        environment
                .getPropertySources()
                .addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }

    /**
     * The tracing settings of OpenTelemetry's standard variables, which Spring Boot does not read:
     *
     * <ul>
     *   <li>{@code OTEL_EXPORTER_OTLP_TRACES_ENDPOINT}, or {@code OTEL_EXPORTER_OTLP_ENDPOINT} with
     *       {@code /v1/traces} added for OTLP/HTTP: where spans go. Without either (or Spring
     *       Boot's own property), spans are not exported, though logs still carry trace ids.
     *   <li>{@code OTEL_EXPORTER_OTLP_PROTOCOL}: {@code http/protobuf} (the default) or {@code
     *       grpc}.
     *   <li>{@code OTEL_TRACES_SAMPLER} and {@code OTEL_TRACES_SAMPLER_ARG}: the sampler and its
     *       ratio, {@code parentbased_always_on} by default. The parent-based samplers follow the
     *       caller's decision, so that a trace is kept or dropped as a whole across the services:
     *       the ratio applies where a trace starts, at the gateway.
     *   <li>{@code OTEL_SDK_DISABLED=true}: no tracing at all.
     * </ul>
     */
    static void tracing(ConfigurableEnvironment environment, Map<String, Object> defaults) {
        if ("true".equalsIgnoreCase(text(environment, "OTEL_SDK_DISABLED", "false"))) {
            defaults.put("management.tracing.enabled", "false");
        }
        boolean grpc =
                "grpc".equalsIgnoreCase(text(environment, "OTEL_EXPORTER_OTLP_PROTOCOL", ""));
        if (grpc) {
            defaults.put("management.opentelemetry.tracing.export.otlp.transport", "grpc");
        }
        String endpoint = text(environment, "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT", null);
        String base = text(environment, "OTEL_EXPORTER_OTLP_ENDPOINT", null);
        if (endpoint == null && base != null) {
            String trimmed = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
            endpoint = grpc ? trimmed : trimmed + "/v1/traces";
        }
        if (endpoint != null) {
            defaults.put("management.opentelemetry.tracing.export.otlp.endpoint", endpoint);
        } else if (!environment.containsProperty(
                "management.opentelemetry.tracing.export.otlp.endpoint")) {
            defaults.put("management.tracing.export.enabled", "false");
        }
        String sampler = text(environment, "OTEL_TRACES_SAMPLER", "parentbased_always_on");
        defaults.put("management.opentelemetry.tracing.sampler", toSampler(sampler));
        defaults.put(
                "management.tracing.sampling.probability",
                samplerRatio(text(environment, "OTEL_TRACES_SAMPLER_ARG", null)));
    }

    /**
     * Spring Boot's name for the sampler that OTEL_TRACES_SAMPLER names, as the specification
     * defines them, or parent-based-always-on.
     */
    static String toSampler(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "always_on" -> "always-on";
            case "always_off" -> "always-off";
            case "traceidratio" -> "trace-id-ratio";
            case "parentbased_always_off" -> "parent-based-always-off";
            case "parentbased_traceidratio" -> "parent-based-trace-id-ratio";
            default -> "parent-based-always-on";
        };
    }

    /**
     * OTEL_TRACES_SAMPLER_ARG, the share of traces to keep, if it is a number from 0 to 1, or 1.
     */
    static String samplerRatio(String argument) {
        if (argument == null) {
            return "1.0";
        }
        try {
            double ratio = Double.parseDouble(argument);
            return ratio >= 0 && ratio <= 1 ? String.valueOf(ratio) : "1.0";
        } catch (NumberFormatException e) {
            return "1.0";
        }
    }

    /**
     * After Spring Boot has read the configuration files, so that the active profiles are known.
     */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    /** A LOG_LEVEL value as Spring Boot names it. */
    static String toLogLevel(String level) {
        String name = level.trim().toLowerCase(Locale.ROOT);
        return switch (name) {
            case "silent" -> "off";
            case "fatal" -> "error";
            default -> name;
        };
    }

    /** An environment variable's value, or the default when it is unset or blank. */
    static String text(ConfigurableEnvironment environment, String name, String defaultValue) {
        String value = environment.getProperty(name);
        return StringUtils.hasText(value) ? value.trim() : defaultValue;
    }

    private static String serviceVersion(
            ConfigurableEnvironment environment, SpringApplication application) {
        String version = environment.getProperty("SERVICE_VERSION");
        if (StringUtils.hasText(version)) {
            return version.trim();
        }
        Class<?> mainClass = application.getMainApplicationClass();
        String implementationVersion =
                mainClass == null ? null : mainClass.getPackage().getImplementationVersion();
        return implementationVersion == null ? "unknown" : implementationVersion;
    }

    private static String deploymentEnvironment(ConfigurableEnvironment environment) {
        String name = environment.getProperty("DEPLOYMENT_ENVIRONMENT");
        if (StringUtils.hasText(name)) {
            return name.trim();
        }
        return Arrays.stream(environment.getActiveProfiles()).findFirst().orElse("development");
    }
}
