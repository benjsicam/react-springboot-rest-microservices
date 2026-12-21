package com.benjsicam.blog.gateway.events;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * An event bus over Redis pub/sub, shared by every gateway replica: each topic is a channel, under
 * a prefix that keeps environments sharing a Redis apart.
 *
 * <p>Events carry the trace context of the request that published them (W3C traceparent, in a
 * {@value #TRACE_CONTEXT_KEY} member taken off before delivery), so that each event a replica
 * receives is a consumer span of that request's trace: the trace shows which replicas got the
 * event, and the calls the streams made for it.
 */
public class RedisEventBus implements EventBus, MessageListener {

    /** The member of an event's JSON object that carries the trace context of its publisher. */
    static final String TRACE_CONTEXT_KEY = "_traceContext";

    private static final Logger log = LoggerFactory.getLogger(RedisEventBus.class);

    private final StringRedisTemplate redis;
    private final String channelPrefix;
    private final JsonMapper json;
    private final Tracer tracer;
    private final Propagator propagator;
    private final Map<String, List<Consumer<Delivery>>> listeners = new ConcurrentHashMap<>();

    public RedisEventBus(
            StringRedisTemplate redis,
            RedisMessageListenerContainer container,
            String channelPrefix,
            JsonMapper json,
            Tracer tracer,
            Propagator propagator) {
        this.redis = redis;
        this.channelPrefix = channelPrefix;
        this.json = json;
        this.tracer = tracer;
        this.propagator = propagator;
        container.addMessageListener(
                this,
                List.of(
                        new ChannelTopic(channel(POST_ADDED)),
                        new ChannelTopic(channel(COMMENT_ADDED))));
    }

    /** Publishes an event in a producer span, with the trace context of that span. */
    @Override
    public void publish(String topic, String payload) {
        String channel = channel(topic);
        Span span = messagingSpan(tracer.spanBuilder(), topic, channel, "send", Span.Kind.PRODUCER);
        try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
            JsonNode event = json.readTree(payload);
            if (event instanceof ObjectNode object) {
                Map<String, String> traceContext = new HashMap<>();
                propagator.inject(span.context(), traceContext, Map::put);
                if (!traceContext.isEmpty()) {
                    object.set(TRACE_CONTEXT_KEY, json.valueToTree(traceContext));
                }
            }
            redis.convertAndSend(channel, json.writeValueAsString(event));
        } catch (RuntimeException e) {
            span.error(e);
            throw e;
        } finally {
            span.end();
        }
    }

    @Override
    public Subscription subscribe(String topic, Consumer<Delivery> listener) {
        List<Consumer<Delivery>> topicListeners =
                listeners.computeIfAbsent(topic, name -> new CopyOnWriteArrayList<>());
        topicListeners.add(listener);
        return () -> topicListeners.remove(listener);
    }

    /**
     * Hands an event to the subscribers, in a consumer span of the publisher's trace (or of a new
     * one, when the event names no trace).
     */
    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        String topic = channel.substring(channelPrefix.length());
        JsonNode event;
        try {
            event = json.readTree(message.getBody());
        } catch (JacksonException e) {
            log.atWarn().addKeyValue("topic", topic).log("Event dropped: not JSON");
            return;
        }
        Span.Builder parent = null;
        if (event instanceof ObjectNode object
                && object.get(TRACE_CONTEXT_KEY) instanceof ObjectNode carried) {
            Map<String, String> traceContext = new HashMap<>();
            carried.properties()
                    .forEach(
                            entry -> traceContext.put(entry.getKey(), entry.getValue().asString()));
            object.remove(TRACE_CONTEXT_KEY);
            parent = propagator.extract(traceContext, Map::get);
        }
        Span span =
                parent == null
                        ? messagingSpan(
                                tracer.spanBuilder().setNoParent(),
                                topic,
                                channel,
                                "process",
                                Span.Kind.CONSUMER)
                        : messagingSpan(parent, topic, channel, "process", Span.Kind.CONSUMER);
        try {
            Delivery delivery = new Delivery(json.writeValueAsString(event), span);
            for (Consumer<Delivery> listener : listeners.getOrDefault(topic, List.of())) {
                listener.accept(delivery);
            }
        } finally {
            span.end();
        }
    }

    private String channel(String topic) {
        return channelPrefix + topic;
    }

    private static Span messagingSpan(
            Span.Builder builder, String topic, String channel, String operation, Span.Kind kind) {
        return builder.name(operation + " " + topic)
                .kind(kind)
                .tag("messaging.system.name", "redis")
                .tag("messaging.destination.name", channel)
                .tag("messaging.operation.type", operation)
                .start();
    }
}
