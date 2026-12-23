package com.benjsicam.blog.data;

import org.testcontainers.postgresql.PostgreSQLContainer;

/** The PostgreSQL that the integration tests share, started once for the whole run. */
public final class PostgresContainers {

    public static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:18-alpine");

    static {
        POSTGRES.start();
    }

    private PostgresContainers() {}
}
