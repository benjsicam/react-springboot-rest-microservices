package com.benjsicam.blog.gateway.testing;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;

/** An open text/event-stream response, read one event at a time, as EventSource would. */
public final class EventStreamReader implements AutoCloseable {

    private static final String END = "\u0000end";

    /** An event: its name, its data parsed as JSON, and the stream's other fields (id, retry). */
    public record Event(String event, JsonNode data, Map<String, String> fields) {}

    private final HttpClient client;
    private final HttpResponse<Stream<String>> response;
    private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
    private final CompletableFuture<Void> reading;

    private EventStreamReader(HttpClient client, HttpResponse<Stream<String>> response) {
        this.client = client;
        this.response = response;
        this.reading =
                CompletableFuture.runAsync(() -> {
                    try (Stream<String> body = response.body()) {
                        body.forEach(lines::add);
                    } catch (RuntimeException e) {
                        // Closed by the test
                    } finally {
                        lines.add(END);
                    }
                });
    }

    public static EventStreamReader open(String url) {
        return open(url, Map.of());
    }

    /** Opens a stream, once its response headers have come. */
    public static EventStreamReader open(String url, Map<String, String> headers) {
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest.Builder request =
                HttpRequest.newBuilder(URI.create(url))
                        .header("accept", "text/event-stream")
                        .timeout(Duration.ofSeconds(10));
        headers.forEach(request::header);
        try {
            return new EventStreamReader(
                    client, client.send(request.build(), BodyHandlers.ofLines()));
        } catch (IOException e) {
            client.close();
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            client.close();
            throw new IllegalStateException(e);
        }
    }

    /** A response header, or null. */
    public String header(String name) {
        return response.headers().firstValue(name).orElse(null);
    }

    public HttpResponse<Stream<String>> response() {
        return response;
    }

    /**
     * The next block of fields, comments left out, whether it names an event or not (as the retry
     * field alone).
     */
    public Map<String, String> nextBlock(Duration timeout) {
        Map<String, String> fields = new LinkedHashMap<>();
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            String line;
            try {
                line = lines.poll(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            if (line == null) {
                throw new AssertionError("No event in time");
            }
            if (line.equals(END)) {
                throw new AssertionError("The stream ended");
            }
            if (line.isEmpty()) {
                if (!fields.isEmpty()) {
                    return fields;
                }
                continue;
            }
            if (line.startsWith(":")) {
                fields.put(":comment", line.substring(1).trim());
                continue;
            }
            int colon = line.indexOf(':');
            String name = colon < 0 ? line : line.substring(0, colon);
            String value = colon < 0 ? "" : line.substring(colon + 1).stripLeading();
            fields.merge(name, value, (a, b) -> a + "\n" + b);
        }
    }

    /**
     * The next event (comments and the retry field alone are skipped), with its data parsed as
     * JSON.
     */
    public Event next(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            Map<String, String> fields =
                    nextBlock(Duration.ofNanos(Math.max(0, deadline - System.nanoTime())));
            if (fields.containsKey("event")) {
                return new Event(
                        fields.get("event"), Api.JSON.readTree(fields.get("data")), fields);
            }
        }
    }

    public Event next() {
        return next(Duration.ofSeconds(5));
    }

    /** Asserts that no event comes within a moment. */
    public void expectNoEvent(Duration within) {
        try {
            Event event = next(within);
            throw new IllegalStateException("Unexpected event: " + event);
        } catch (AssertionError expected) {
            // Nothing came
        }
    }

    @Override
    public void close() {
        reading.cancel(true);
        try {
            response.body().close();
        } catch (RuntimeException e) {
            // Already closed
        }
        client.shutdownNow();
    }
}
