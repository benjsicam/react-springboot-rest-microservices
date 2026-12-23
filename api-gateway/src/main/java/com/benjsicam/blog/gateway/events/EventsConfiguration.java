package com.benjsicam.blog.gateway.events;

import com.benjsicam.blog.gateway.GatewayProperties;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.json.JsonMapper;

/** The event bus of the live events, over Redis pub/sub. */
@Configuration(proxyBeanMethods = false)
public class EventsConfiguration {

    /**
     * Receives the events of every replica. They are handed to the streams on the thread that
     * receives them, in order: that only queues them, each stream answers its own on a thread of
     * its own.
     */
    @Bean
    RedisMessageListenerContainer eventListenerContainer(RedisConnectionFactory connections) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connections);
        container.setTaskExecutor(new SyncTaskExecutor());
        return container;
    }

    @Bean
    EventBus eventBus(
            StringRedisTemplate redis,
            RedisMessageListenerContainer eventListenerContainer,
            GatewayProperties properties,
            JsonMapper json,
            ObjectProvider<Tracer> tracer,
            ObjectProvider<Propagator> propagator) {
        return new RedisEventBus(
                redis,
                eventListenerContainer,
                properties.eventsChannel(),
                json,
                tracer.getIfAvailable(() -> Tracer.NOOP),
                propagator.getIfAvailable(() -> Propagator.NOOP));
    }
}
