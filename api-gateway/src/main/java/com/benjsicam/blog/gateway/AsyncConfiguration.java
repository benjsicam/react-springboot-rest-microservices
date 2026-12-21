package com.benjsicam.blog.gateway;

import io.micrometer.context.ContextSnapshotFactory;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;

/**
 * Work the gateway hands to the application's task executor (virtual threads), such as sending a mail or serving an
 * event stream, carries on the request that started it: its log lines have the request's id, and its spans are in the
 * request's trace.
 */
@Configuration(proxyBeanMethods = false)
public class AsyncConfiguration {

    @Bean
    TaskDecorator requestContextTaskDecorator() {
        ContextSnapshotFactory snapshots = ContextSnapshotFactory.builder().build();
        return task -> {
            Map<String, String> logContext = MDC.getCopyOfContextMap();
            Runnable traced = snapshots.captureAll().wrap(task);
            return () -> {
                if (logContext != null) {
                    MDC.setContextMap(logContext);
                }
                try {
                    traced.run();
                } finally {
                    MDC.clear();
                }
            };
        };
    }
}
