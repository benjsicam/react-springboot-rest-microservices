package com.benjsicam.blog.data;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The settings of a service that keeps records.
 *
 * @param schema the database schema of the service's tables (DB_SCHEMA)
 * @param cacheTtl how long a record stays cached (CACHE_TTL_SECONDS)
 * @param readinessTimeout how long the readiness check waits for the database
 */
@ConfigurationProperties("blog.data")
public record DataProperties(
        @DefaultValue("public") String schema,
        @DefaultValue("300s") Duration cacheTtl,
        @DefaultValue("3s") Duration readinessTimeout) {}
