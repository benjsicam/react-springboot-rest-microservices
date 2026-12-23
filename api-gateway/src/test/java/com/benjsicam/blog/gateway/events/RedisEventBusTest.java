package com.benjsicam.blog.gateway.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.benjsicam.blog.gateway.testing.LogCapture;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.json.JsonMapper;

class RedisEventBusTest {

    private static final String PREFIX = "test:events:";
    private static final String TRACEPARENT =
            "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RedisMessageListenerContainer container =
            mock(RedisMessageListenerContainer.class);
    private final Propagator propagator = mock(Propagator.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final RedisEventBus bus =
            new RedisEventBus(redis, container, PREFIX, json, Tracer.NOOP, propagator);
    private final LogCapture logs = LogCapture.of(RedisEventBus.class);

    @AfterEach
    void closeLogs() {
        logs.close();
    }

    private String published() {
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(redis).convertAndSend(eq(PREFIX + EventBus.POST_ADDED), message.capture());
        return message.getValue();
    }

    private void receive(String topic, String body) {
        bus.onMessage(
                new DefaultMessage(
                        (PREFIX + topic).getBytes(StandardCharsets.UTF_8),
                        body.getBytes(StandardCharsets.UTF_8)),
                null);
    }

    @Test
    void listensToTheChannelOfEachTopicUnderItsPrefix() {
        verify(container).addMessageListener(eq(bus), any(java.util.Collection.class));
    }

    @Test
    void publishesAnEventWithTheTraceContextOfItsPublisher() {
        doAnswer(
                        invocation -> {
                            Propagator.Setter<Map<String, String>> setter =
                                    invocation.getArgument(2);
                            setter.set(invocation.getArgument(1), "traceparent", TRACEPARENT);
                            return null;
                        })
                .when(propagator)
                .inject(any(), anyMap(), any());

        bus.publish(EventBus.POST_ADDED, "{\"id\":\"p1\"}");

        assertThat(json.readTree(published()))
                .isEqualTo(
                        json.readTree(
                                "{\"id\":\"p1\",\"_traceContext\":{\"traceparent\":\""
                                        + TRACEPARENT
                                        + "\"}}"));
    }

    @Test
    void publishesAnEventAsItIsWithoutATraceContext() {
        bus.publish(EventBus.POST_ADDED, "{\"id\":\"p1\"}");

        assertThat(published()).isEqualTo("{\"id\":\"p1\"}");
    }

    @Test
    void publishesAnEventThatIsNotAnObjectAsItIs() {
        bus.publish(EventBus.POST_ADDED, "[\"p1\"]");

        assertThat(published()).isEqualTo("[\"p1\"]");
    }

    @Test
    void failsToPublishWhileRedisIsDown() {
        doThrow(new RedisConnectionFailureException("down"))
                .when(redis)
                .convertAndSend(any(), any());

        assertThatThrownBy(() -> bus.publish(EventBus.POST_ADDED, "{}"))
                .isInstanceOf(RedisConnectionFailureException.class);
    }

    @Test
    void handsAnEventToTheSubscribersOfItsTopicWithoutItsTraceContext() {
        when(propagator.extract(anyMap(), any())).thenReturn(Tracer.NOOP.spanBuilder());
        List<String> posts = new CopyOnWriteArrayList<>();
        List<String> comments = new CopyOnWriteArrayList<>();
        bus.subscribe(EventBus.POST_ADDED, delivery -> posts.add(delivery.payload()));
        bus.subscribe(EventBus.COMMENT_ADDED, delivery -> comments.add(delivery.payload()));

        receive(
                EventBus.POST_ADDED,
                "{\"id\":\"p1\",\"_traceContext\":{\"traceparent\":\"" + TRACEPARENT + "\"}}");
        receive(EventBus.POST_ADDED, "{\"id\":\"p2\"}");

        assertThat(posts).containsExactly("{\"id\":\"p1\"}", "{\"id\":\"p2\"}");
        assertThat(comments).isEmpty();
        verify(propagator).extract(eq(Map.of("traceparent", TRACEPARENT)), any());
    }

    @Test
    void stopsHandingEventsToAListenerThatUnsubscribed() {
        List<String> received = new CopyOnWriteArrayList<>();
        EventBus.Subscription subscription =
                bus.subscribe(EventBus.POST_ADDED, delivery -> received.add(delivery.payload()));

        receive(EventBus.POST_ADDED, "{\"id\":\"p1\"}");
        subscription.close();
        receive(EventBus.POST_ADDED, "{\"id\":\"p2\"}");

        assertThat(received).containsExactly("{\"id\":\"p1\"}");
    }

    @Test
    void dropsAnEventThatIsNotJson() {
        List<String> received = new CopyOnWriteArrayList<>();
        bus.subscribe(EventBus.POST_ADDED, delivery -> received.add(delivery.payload()));

        receive(EventBus.POST_ADDED, "{not json");

        assertThat(received).isEmpty();
        assertThat(logs.entries("Event dropped: not JSON"))
                .singleElement()
                .satisfies(entry ->
                        assertThat(entry.keyValues()).containsEntry("topic", EventBus.POST_ADDED));
    }
}
