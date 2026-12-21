package com.benjsicam.blog.data.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class DataEnvironmentPostProcessorTest {

    private final DataEnvironmentPostProcessor processor = new DataEnvironmentPostProcessor();

    @Test
    void defaultsToALocalDatabaseAndCache() {
        StandardEnvironment environment = environment(Map.of());

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://localhost:5432/postgres");
        assertThat(environment.getProperty("spring.flyway.url")).isNull();
        assertThat(environment.getProperty("spring.flyway.enabled")).isEqualTo("true");
        assertThat(environment.getProperty("spring.jpa.properties.hibernate.default_schema"))
                .isEqualTo("public");
        assertThat(environment.getProperty("spring.data.redis.host")).isEqualTo("localhost");
        assertThat(environment.getProperty("spring.data.redis.password")).isNull();
        assertThat(environment.getProperty("blog.data.cache-ttl")).isEqualTo("300s");
        assertThat(environment.getProperty("jdbc.includes")).isEqualTo("query");
        assertThat(processor.getOrder()).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void readsTheServicesEnvironmentVariables() {
        StandardEnvironment environment =
                environment(
                        Map.ofEntries(
                                Map.entry("DB_HOST", "posts-pgbouncer"),
                                Map.entry("DB_PORT", "6432"),
                                Map.entry("DB_DIRECT_HOST", "posts-db"),
                                Map.entry("DB_DATABASE", "blog"),
                                Map.entry("DB_USERNAME", "app"),
                                Map.entry("DB_PASSWORD", "secret"),
                                Map.entry("DB_SCHEMA", "posts"),
                                Map.entry("DB_MIGRATE", "false"),
                                Map.entry("REDIS_HOST", "entity-cache"),
                                Map.entry("REDIS_PASSWORD", "redis-secret"),
                                Map.entry("CACHE_TTL_SECONDS", "60")));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://posts-pgbouncer:6432/blog");
        assertThat(environment.getProperty("spring.datasource.username")).isEqualTo("app");
        // Migrations bypass PgBouncer, on the run-time port unless DB_DIRECT_PORT says otherwise
        assertThat(environment.getProperty("spring.flyway.url"))
                .isEqualTo("jdbc:postgresql://posts-db:6432/blog");
        assertThat(environment.getProperty("spring.flyway.password")).isEqualTo("secret");
        assertThat(environment.getProperty("spring.flyway.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("spring.flyway.schemas")).isEqualTo("posts");
        assertThat(environment.getProperty("blog.data.schema")).isEqualTo("posts");
        assertThat(environment.getProperty("spring.data.redis.host")).isEqualTo("entity-cache");
        assertThat(environment.getProperty("spring.data.redis.password")).isEqualTo("redis-secret");
        assertThat(environment.getProperty("blog.data.cache-ttl")).isEqualTo("60s");
    }

    @Test
    void letsSpringsOwnPropertiesWin() {
        StandardEnvironment environment =
                environment(
                        Map.of(
                                "spring.datasource.url",
                                "jdbc:postgresql://elsewhere:5432/postgres"));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://elsewhere:5432/postgres");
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
