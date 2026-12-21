package com.benjsicam.blog.data.jpa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.grpc.Context;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

class DatabaseReadinessCheckTest {

    private static final Context.Key<String> CALL = Context.key("call");

    @Test
    void queriesInTheGrpcContextOfTheCallItServes() throws Exception {
        JdbcClient jdbc = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
        AtomicReference<String> seen = new AtomicReference<>();
        when(jdbc.sql("SELECT 1").query(Integer.class).single())
                .thenAnswer(invocation -> {
                    seen.set(CALL.get());
                    return 1;
                });
        DatabaseReadinessCheck check = new DatabaseReadinessCheck(jdbc, Duration.ofSeconds(1));

        boolean ready = Context.current().withValue(CALL, "health-check").call(check::isReady);

        assertThat(ready).isTrue();
        assertThat(seen).hasValue("health-check");
    }
}
