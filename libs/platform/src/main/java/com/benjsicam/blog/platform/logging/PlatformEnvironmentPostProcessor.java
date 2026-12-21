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
 *       {@code deployment.environment.name} of the spans. OpenTelemetry's own {@code OTEL_*}
 *       variables are mapped by Spring Boot.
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

        // The services serve on virtual threads: they block on databases and other services while
        // they serve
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

        // Every trace that starts is kept, unless OTEL_TRACES_SAMPLER_ARG says otherwise: the ratio
        // applies where a trace starts, at the gateway, and the microservices follow their caller's
        // decision
        defaults.put("management.tracing.sampling.probability", "1.0");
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
