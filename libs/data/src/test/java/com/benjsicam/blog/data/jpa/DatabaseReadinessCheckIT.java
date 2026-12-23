package com.benjsicam.blog.data.jpa;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.data.PostgresContainers;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.AbstractDataSource;

class DatabaseReadinessCheckIT {

    @Test
    void isReadyWhenTheDatabaseAnswers() {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(PostgresContainers.POSTGRES.getJdbcUrl());
        dataSource.setUser(PostgresContainers.POSTGRES.getUsername());
        dataSource.setPassword(PostgresContainers.POSTGRES.getPassword());

        assertThat(
                        new DatabaseReadinessCheck(
                                        JdbcClient.create(dataSource), Duration.ofSeconds(3))
                                .isReady())
                .isTrue();
    }

    @Test
    void isNotReadyWhenTheDatabaseIsDown() {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl("jdbc:postgresql://localhost:1/postgres");

        assertThat(
                        new DatabaseReadinessCheck(
                                        JdbcClient.create(dataSource), Duration.ofSeconds(3))
                                .isReady())
                .isFalse();
    }

    @Test
    void isNotReadyWhenTheDatabaseIsSlow() {
        // A pool (or PgBouncer) that takes long to hand out a connection
        DataSource slow =
                new AbstractDataSource() {
                    @Override
                    public Connection getConnection() throws SQLException {
                        try {
                            Thread.sleep(5_000);
                        } catch (InterruptedException error) {
                            Thread.currentThread().interrupt();
                        }
                        throw new SQLException("too late");
                    }

                    @Override
                    public Connection getConnection(String username, String password)
                            throws SQLException {
                        return getConnection();
                    }
                };
        Instant start = Instant.now();

        boolean ready =
                new DatabaseReadinessCheck(JdbcClient.create(slow), Duration.ofMillis(200))
                        .isReady();

        assertThat(ready).isFalse();
        assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void writesTimestampsToTheMillisecond() {
        assertThat(Timestamps.format(Instant.parse("2026-12-21T10:15:30Z")))
                .isEqualTo("2026-12-21T10:15:30.000Z");
        assertThat(Timestamps.format(Instant.parse("2026-12-21T10:15:30.123456Z")))
                .isEqualTo("2026-12-21T10:15:30.123Z");
        assertThat(Timestamps.now().getNano() % 1_000_000).isZero();
    }
}
