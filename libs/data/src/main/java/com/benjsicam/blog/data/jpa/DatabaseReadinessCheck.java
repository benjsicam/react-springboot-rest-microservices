package com.benjsicam.blog.data.jpa;

import com.benjsicam.blog.platform.grpc.ReadinessCheck;
import io.grpc.Context;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Ready when the database answers a query within a few seconds, which a probe can wait for: waiting
 * for a connection from a busy pool (or PgBouncer) counts.
 */
public class DatabaseReadinessCheck implements ReadinessCheck {

    private static final Logger log = LoggerFactory.getLogger(DatabaseReadinessCheck.class);

    private final JdbcClient jdbc;
    private final Duration timeout;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public DatabaseReadinessCheck(JdbcClient jdbc, Duration timeout) {
        this.jdbc = jdbc;
        this.timeout = timeout;
    }

    @Override
    public boolean isReady() {
        // In the call's gRPC context, which tells the query it serves a probe's quiet call
        Future<Integer> answer =
                executor.submit(
                        Context.current()
                                .wrap(() -> jdbc.sql("SELECT 1").query(Integer.class).single()));
        try {
            return answer.get(timeout.toMillis(), TimeUnit.MILLISECONDS) == 1;
        } catch (TimeoutException error) {
            answer.cancel(true);
            log.warn("The database did not answer within {} ms", timeout.toMillis());
            return false;
        } catch (ExecutionException error) {
            log.atWarn().setCause(error.getCause()).log("The database is unavailable");
            return false;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
