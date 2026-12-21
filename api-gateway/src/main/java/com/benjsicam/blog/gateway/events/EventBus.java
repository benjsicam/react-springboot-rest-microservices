package com.benjsicam.blog.gateway.events;

import io.micrometer.tracing.Span;
import java.util.function.Consumer;

/** Carries live events (a post or comment added) to the event streams of every gateway replica. */
public interface EventBus {

    /** The event of a published post: the topic, and the name of the stream's events. */
    String POST_ADDED = "post-added";

    /** The event of a new comment. */
    String COMMENT_ADDED = "comment-added";

    /** Sends an event, a record as JSON, to every subscriber of the topic, on every replica. */
    void publish(String topic, String payload);

    /** Delivers the events of a topic from now on, until the subscription is closed. */
    Subscription subscribe(String topic, Consumer<Delivery> listener);

    /**
     * An event as a subscriber receives it: the record as JSON, and the span of its delivery to
     * this replica, in the trace of the request that published it, for the work done for it.
     */
    record Delivery(String payload, Span span) {}

    /** A subscription to a topic, which stops its deliveries once closed. */
    interface Subscription extends AutoCloseable {

        @Override
        void close();
    }
}
