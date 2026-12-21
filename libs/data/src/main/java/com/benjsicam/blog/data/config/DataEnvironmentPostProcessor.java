package com.benjsicam.blog.data.config;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;

/**
 * The database and cache settings of a service that keeps records, from the environment variables
 * the services have always read, which Spring's own properties ({@code SPRING_DATASOURCE_URL}, for
 * instance) override:
 *
 * <ul>
 *   <li>{@code DB_HOST}, {@code DB_PORT}, {@code DB_DATABASE}, {@code DB_USERNAME}, {@code
 *       DB_PASSWORD}: the database the service queries at run time, PgBouncer when it is in front
 *       of PostgreSQL.
 *   <li>{@code DB_DIRECT_HOST}, {@code DB_DIRECT_PORT}: PostgreSQL itself, for the migrations,
 *       which must bypass a transaction-mode pooler. Without them, migrations use the run-time
 *       database.
 *   <li>{@code DB_SCHEMA}: the schema of the service's tables ({@code public}). {@code DB_MIGRATE}:
 *       whether the service applies its migrations when it starts ({@code true}).
 *   <li>{@code REDIS_HOST}, {@code REDIS_PORT}, {@code REDIS_PASSWORD}: the read cache. {@code
 *       CACHE_TTL_SECONDS}: how long a record stays cached (300).
 * </ul>
 */
public class DataEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /** The name of the property source this adds, last, so that anything else wins over it. */
    public static final String PROPERTY_SOURCE_NAME = "blogDataDefaults";

    @Override
    public void postProcessEnvironment(
            ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> defaults = new HashMap<>();
        String database = text(environment, "DB_DATABASE", "postgres");
        String username = text(environment, "DB_USERNAME", "postgres");
        String password = environment.getProperty("DB_PASSWORD", "");
        String schema = text(environment, "DB_SCHEMA", "public");

        defaults.put(
                "spring.datasource.url",
                jdbcUrl(
                        text(environment, "DB_HOST", "localhost"),
                        text(environment, "DB_PORT", "5432"),
                        database));
        defaults.put("spring.datasource.username", username);
        defaults.put("spring.datasource.password", password);

        String directHost = environment.getProperty("DB_DIRECT_HOST");
        if (StringUtils.hasText(directHost)) {
            String directPort =
                    text(environment, "DB_DIRECT_PORT", text(environment, "DB_PORT", "5432"));
            defaults.put("spring.flyway.url", jdbcUrl(directHost.trim(), directPort, database));
            defaults.put("spring.flyway.user", username);
            defaults.put("spring.flyway.password", password);
        }
        defaults.put("spring.flyway.enabled", text(environment, "DB_MIGRATE", "true"));
        defaults.put("spring.flyway.schemas", schema);
        defaults.put("spring.flyway.default-schema", schema);
        defaults.put("spring.jpa.properties.hibernate.default_schema", schema);
        defaults.put("spring.jpa.hibernate.ddl-auto", "none");
        defaults.put("spring.jpa.open-in-view", "false");
        defaults.put("blog.data.schema", schema);
        // A span for each query, under the call that made it, and none for each connection taken
        // from the pool or result set read, which would triple the spans of a call (and start
        // traces of their own when the pool opens connections in the background)
        defaults.put("jdbc.includes", "query");

        defaults.put("spring.data.redis.host", text(environment, "REDIS_HOST", "localhost"));
        defaults.put("spring.data.redis.port", text(environment, "REDIS_PORT", "6379"));
        String redisPassword = environment.getProperty("REDIS_PASSWORD");
        if (StringUtils.hasText(redisPassword)) {
            defaults.put("spring.data.redis.password", redisPassword);
        }
        // A cache that is slow to answer is skipped, not waited for
        defaults.put("spring.data.redis.timeout", "500ms");
        defaults.put("spring.data.redis.connect-timeout", "500ms");
        defaults.put("blog.data.cache-ttl", text(environment, "CACHE_TTL_SECONDS", "300") + "s");

        environment
                .getPropertySources()
                .addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }

    /** After Spring Boot has read the configuration files. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    static String jdbcUrl(String host, String port, String database) {
        return "jdbc:postgresql://"
                + host
                + ":"
                + port
                + "/"
                + URLEncoder.encode(database, StandardCharsets.UTF_8);
    }

    private static String text(
            ConfigurableEnvironment environment, String name, String defaultValue) {
        String value = environment.getProperty(name);
        return StringUtils.hasText(value) ? value.trim() : defaultValue;
    }
}
