package com.benjsicam.blog.gateway.http;

import com.benjsicam.blog.platform.RequestIds;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The first filter of every request. It gives the request its id (a usable X-Request-Id from the
 * client or a proxy in front of the gateway, or a new one), which every log line of the request,
 * the calls it makes to the microservices, its errors and its response carry; reads the client's
 * address (see {@link ClientAddresses}); and logs one line once the request is answered, without
 * its query string, headers or body, which may hold personal data or credentials.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestTrackingFilter extends OncePerRequestFilter {

    /** The request attribute that holds the request's id. */
    public static final String REQUEST_ID_ATTRIBUTE =
            RequestTrackingFilter.class.getName() + ".requestId";

    /** Paths whose requests are not logged: the probes call them every few seconds. */
    private static final Set<String> UNLOGGED_PATHS = Set.of("/healthz", "/readyz");

    private static final Logger log = LoggerFactory.getLogger(RequestTrackingFilter.class);

    private final ClientAddresses clientAddresses;

    public RequestTrackingFilter(ClientAddresses clientAddresses) {
        this.clientAddresses = clientAddresses;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = RequestIds.fromOrNew(request.getHeader(RequestIds.HEADER));
        String clientAddress = clientAddresses.resolve(request);
        request.setAttribute(REQUEST_ID_ATTRIBUTE, requestId);
        request.setAttribute(ClientAddresses.ATTRIBUTE, clientAddress);
        // Every response tells its request id, for a client to quote when it reports a problem
        response.setHeader(RequestIds.HEADER, requestId);
        // Whether a response may be shared depends on the Origin header (see
        // SecurityConfiguration's CORS)
        response.addHeader(HttpHeaders.VARY, HttpHeaders.ORIGIN);

        long start = System.nanoTime();
        MDC.put(RequestIds.MDC_KEY, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            if (!request.isAsyncStarted() && !UNLOGGED_PATHS.contains(request.getRequestURI())) {
                logRequest(request, response, clientAddress, start);
            }
            MDC.remove(RequestIds.MDC_KEY);
        }
    }

    /** An event stream is logged once it ends, by the async dispatch that ends it. */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    private static void logRequest(
            HttpServletRequest request,
            HttpServletResponse response,
            String clientAddress,
            long start) {
        int status = response.getStatus();
        Level level = status >= 500 ? Level.ERROR : status >= 400 ? Level.WARN : Level.INFO;
        log.atLevel(level)
                .addKeyValue("http.request.method", request.getMethod())
                .addKeyValue("url.path", request.getRequestURI())
                .addKeyValue("client.address", clientAddress)
                .addKeyValue("user_agent.original", request.getHeader(HttpHeaders.USER_AGENT))
                .addKeyValue("http.response.status_code", status)
                .addKeyValue("event.duration_ms", (System.nanoTime() - start) / 1_000_000)
                .log("Request completed");
    }
}
