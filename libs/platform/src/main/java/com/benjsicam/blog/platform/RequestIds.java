package com.benjsicam.blog.platform;

import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The correlation id of a request: the gateway takes it from the {@code X-Request-Id} header (or makes one), sends it
 * to the microservices in the gRPC metadata of the same name, and every service puts it in the log lines and the span
 * of the request.
 */
public final class RequestIds {

    /** The HTTP header, and the gRPC metadata key, that carry a request id between services. */
    public static final String HEADER = "x-request-id";

    /** The MDC key, and so the log field, of the request id. */
    public static final String MDC_KEY = "requestId";

    /** The span attribute that carries the request id, to go from a trace to its logs and back. */
    public static final String SPAN_ATTRIBUTE = "app.request.id";

    // Printable, without spaces, and short: the id comes from another process (in the end, from a
    // client), and goes
    // into every log line of the request
    private static final Pattern VALID = Pattern.compile("^[\\w.:-]{1,128}$");

    private RequestIds() {}

    /** Whether a request id that came from elsewhere can be used as it is. */
    public static boolean isValid(@Nullable String value) {
        return value != null && VALID.matcher(value).matches();
    }

    /** The request id that came with a request, if it is usable, or a new one. */
    public static String fromOrNew(@Nullable String value) {
        return isValid(value) ? value : UUID.randomUUID().toString();
    }
}
