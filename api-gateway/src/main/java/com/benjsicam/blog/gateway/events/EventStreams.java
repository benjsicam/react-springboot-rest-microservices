package com.benjsicam.blog.gateway.events;

import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Live events over Server-Sent Events (text/event-stream), which browsers read with EventSource. A
 * stream stays open until the client goes away or the gateway shuts down; it gets a comment every
 * {@code 25} seconds, so that proxies do not close it for being idle, and tells the client to
 * reconnect after {@code 3} seconds if it drops.
 *
 * <p>Each stream answers its events in turn, on a virtual thread of its own, with its request's id
 * in the calls it makes: a slow client holds up only its own stream.
 */
@Component
public class EventStreams implements SmartLifecycle {

    static final Duration HEARTBEAT = Duration.ofSeconds(25);
    static final Duration RETRY = Duration.ofSeconds(3);

    /** The most events a stream holds for a client that does not keep up; more are left out. */
    private static final int MAX_PENDING = 1000;

    private static final MediaType EVENT_STREAM =
            new MediaType("text", "event-stream", StandardCharsets.UTF_8);
    private static final Logger log = LoggerFactory.getLogger(EventStreams.class);

    /**
     * What a stream sends for an event: the data of an event of its name, or nothing to leave the
     * event out.
     */
    @FunctionalInterface
    public interface EventRenderer {
        Optional<?> render(String payload);
    }

    private final EventBus bus;
    private final AsyncTaskExecutor executor;
    private final Tracer tracer;
    private final Set<Stream> open = ConcurrentHashMap.newKeySet();
    private ScheduledExecutorService heartbeats;
    private volatile boolean running;

    public EventStreams(
            EventBus bus,
            @Qualifier("applicationTaskExecutor") AsyncTaskExecutor executor,
            ObjectProvider<Tracer> tracer) {
        this.bus = bus;
        this.executor = executor;
        this.tracer = tracer.getIfAvailable(() -> Tracer.NOOP);
    }

    /** Opens a stream of a topic's events, each sent as an event named after the topic. */
    public ResponseEntity<SseEmitter> open(String topic, EventRenderer renderer) {
        // No timeout: the stream lasts as long as the client keeps it
        SseEmitter emitter = new SseEmitter(0L);
        Stream stream = new Stream(topic, emitter, renderer);
        open.add(stream);
        emitter.onCompletion(stream::close);
        emitter.onTimeout(stream::close);
        emitter.onError(error -> stream.close());
        stream.subscription = bus.subscribe(topic, stream::offer);
        executor.execute(stream);
        try {
            emitter.send(SseEmitter.event().reconnectTime(RETRY.toMillis()));
        } catch (IOException e) {
            stream.close();
        }
        return ResponseEntity.ok()
                .contentType(EVENT_STREAM)
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform")
                // nginx must pass events on at once, not buffer them
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }

    /** How many streams are open, for the tests. */
    int openStreams() {
        return open.size();
    }

    @Override
    public void start() {
        heartbeats =
                Executors.newSingleThreadScheduledExecutor(
                        Thread.ofVirtual().name("sse-heartbeat").factory());
        heartbeats.scheduleAtFixedRate(
                this::heartbeat, HEARTBEAT.toMillis(), HEARTBEAT.toMillis(), TimeUnit.MILLISECONDS);
        running = true;
    }

    /**
     * Ends every stream before the web server shuts down, which waits for every response to end.
     */
    @Override
    public void stop() {
        running = false;
        heartbeats.shutdownNow();
        for (Stream stream : List.copyOf(open)) {
            stream.emitter.complete();
            stream.close();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }

    private void heartbeat() {
        for (Stream stream : List.copyOf(open)) {
            try {
                stream.emitter.send(SseEmitter.event().comment("ping"));
            } catch (IOException | IllegalStateException e) {
                stream.close();
            }
        }
    }

    private final class Stream implements Runnable {

        private static final EventBus.Delivery END = new EventBus.Delivery("", null);

        private final String topic;
        private final SseEmitter emitter;
        private final EventRenderer renderer;
        private final BlockingQueue<EventBus.Delivery> pending =
                new LinkedBlockingQueue<>(MAX_PENDING);
        private volatile EventBus.Subscription subscription;
        private volatile boolean closed;

        Stream(String topic, SseEmitter emitter, EventRenderer renderer) {
            this.topic = topic;
            this.emitter = emitter;
            this.renderer = renderer;
        }

        void offer(EventBus.Delivery delivery) {
            if (!closed && !pending.offer(delivery)) {
                log.atWarn()
                        .addKeyValue("topic", topic)
                        .log("Event not sent: the client does not keep up");
            }
        }

        @Override
        public void run() {
            try {
                while (!closed) {
                    EventBus.Delivery delivery = pending.take();
                    if (delivery == END) {
                        return;
                    }
                    send(delivery);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private void send(EventBus.Delivery delivery) {
            Optional<?> data;
            try (Tracer.SpanInScope scope = tracer.withSpan(delivery.span())) {
                data = renderer.render(delivery.payload());
            } catch (RuntimeException e) {
                log.atWarn().setCause(e).addKeyValue("topic", topic).log("Event not sent");
                return;
            }
            if (data.isEmpty()) {
                return;
            }
            try {
                emitter.send(
                        SseEmitter.event()
                                .name(topic)
                                .data(data.get(), MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException e) {
                // The client went away
                close();
            }
        }

        void close() {
            if (closed) {
                return;
            }
            closed = true;
            open.remove(this);
            if (subscription != null) {
                subscription.close();
            }
            pending.clear();
            pending.offer(END);
        }
    }
}
