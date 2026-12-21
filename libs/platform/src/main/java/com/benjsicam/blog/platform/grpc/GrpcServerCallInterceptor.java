package com.benjsicam.blog.platform.grpc;

import com.benjsicam.blog.platform.RequestIds;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.ForwardingServerCall;
import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.event.Level;

/**
 * Runs every call with the request id the caller sent in its metadata (or a new one), so that every
 * line logged while handling it carries that id, and logs one line for each call: the method, its
 * gRPC status and how long it took. Neither the request nor the response is logged: they hold
 * personal data.
 *
 * <p>An error thrown while handling a call ends it with the status {@link GrpcErrorTranslator}
 * gives it: the caller's mistakes are logged as warnings, anything else as errors, with the
 * original error and its stack.
 */
public class GrpcServerCallInterceptor implements ServerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(GrpcServerCallInterceptor.class);

    private final GrpcErrorTranslator translator;
    private final Set<String> quietMethods;
    private final Consumer<String> spanTagger;

    /**
     * @param quietMethods the full names of the methods whose successful calls are logged at debug
     *     level, and that run as {@link QuietCalls#isServing() quiet calls}: the ones that probes
     *     and pollers call every few seconds
     * @param spanTagger puts the request id on the span of the call, if the service traces its
     *     calls
     */
    public GrpcServerCallInterceptor(
            GrpcErrorTranslator translator, Set<String> quietMethods, Consumer<String> spanTagger) {
        this.translator = translator;
        this.quietMethods = Set.copyOf(quietMethods);
        this.spanTagger = spanTagger;
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
        String requestId = RequestIds.fromOrNew(headers.get(GrpcMetadataKeys.REQUEST_ID));
        String user = headers.get(GrpcMetadataKeys.USER);
        String method = call.getMethodDescriptor().getFullMethodName();
        boolean quiet = quietMethods.contains(method);
        LoggingServerCall<ReqT, RespT> loggingCall = new LoggingServerCall<>(call, method, quiet);
        Context context =
                Context.current()
                        .withValues(
                                GrpcMetadataKeys.REQUEST_ID_CONTEXT,
                                requestId,
                                GrpcMetadataKeys.USER_CONTEXT,
                                user == null ? "" : user,
                                QuietCalls.SERVING,
                                quiet);

        ServerCall.Listener<ReqT> listener =
                withRequestId(
                        requestId,
                        () -> {
                            try {
                                return Contexts.interceptCall(context, loggingCall, headers, next);
                            } catch (RuntimeException error) {
                                loggingCall.fail(error);
                                return new ServerCall.Listener<ReqT>() {};
                            }
                        });
        return new RequestIdListener<>(listener, loggingCall, requestId);
    }

    private static <T> T withRequestId(String requestId, Supplier<T> action) {
        MDC.put(RequestIds.MDC_KEY, requestId);
        try {
            return action.get();
        } finally {
            MDC.remove(RequestIds.MDC_KEY);
        }
    }

    /**
     * Runs each callback of the call with its request id in the MDC, and ends the call on any error
     * they throw.
     */
    private final class RequestIdListener<ReqT, RespT>
            extends ForwardingServerCallListener.SimpleForwardingServerCallListener<ReqT> {

        private final LoggingServerCall<ReqT, RespT> call;
        private final String requestId;
        private boolean tagged;

        RequestIdListener(
                ServerCall.Listener<ReqT> delegate,
                LoggingServerCall<ReqT, RespT> call,
                String requestId) {
            super(delegate);
            this.call = call;
            this.requestId = requestId;
        }

        @Override
        public void onMessage(ReqT message) {
            run(() -> super.onMessage(message));
        }

        @Override
        public void onHalfClose() {
            run(super::onHalfClose);
        }

        @Override
        public void onCancel() {
            run(super::onCancel);
        }

        @Override
        public void onComplete() {
            run(super::onComplete);
        }

        @Override
        public void onReady() {
            run(super::onReady);
        }

        private void run(Runnable callback) {
            MDC.put(RequestIds.MDC_KEY, requestId);
            try {
                // The span of the call is current in its callbacks (not before), when the service
                // traces its calls
                if (!tagged) {
                    tagged = true;
                    spanTagger.accept(requestId);
                }
                callback.run();
            } catch (RuntimeException error) {
                call.fail(error);
            } finally {
                MDC.remove(RequestIds.MDC_KEY);
            }
        }
    }

    /** Logs the status a call ends with, after giving an unexpected error its status. */
    private final class LoggingServerCall<ReqT, RespT>
            extends ForwardingServerCall.SimpleForwardingServerCall<ReqT, RespT> {

        private final String method;
        private final boolean quiet;
        private final long startNanos = System.nanoTime();
        private final AtomicBoolean closed = new AtomicBoolean();

        LoggingServerCall(ServerCall<ReqT, RespT> delegate, String method, boolean quiet) {
            super(delegate);
            this.method = method;
            this.quiet = quiet;
        }

        @Override
        public void close(Status status, Metadata trailers) {
            Status result = status;
            // An error that another interceptor turned into a status without knowing it
            if (status.getCode() == Status.Code.UNKNOWN && status.getCause() != null) {
                result = translator.toStatus(status.getCause());
            }
            if (closed.compareAndSet(false, true)) {
                logCompletion(result);
            }
            super.close(result, trailers);
        }

        void fail(RuntimeException error) {
            if (closed.get()) {
                log.atError()
                        .setCause(error)
                        .addKeyValue("rpc", method)
                        .log("RPC {} failed after it ended", method);
                return;
            }
            close(translator.toStatus(error), new Metadata());
        }

        private void logCompletion(Status status) {
            long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            String code = status.getCode().name();

            if (status.isOk()) {
                log.atLevel(quiet ? Level.DEBUG : Level.INFO)
                        .addKeyValue("rpc", method)
                        .addKeyValue("code", code)
                        .addKeyValue("durationMs", durationMs)
                        .log("RPC {} completed: {} in {} ms", method, code, durationMs);
            } else if (GrpcErrorTranslator.isClientError(status)) {
                log.atWarn()
                        .addKeyValue("rpc", method)
                        .addKeyValue("code", code)
                        .addKeyValue("durationMs", durationMs)
                        .addKeyValue("reason", status.getDescription())
                        .log(
                                "RPC {} failed: {} in {} ms ({})",
                                method,
                                code,
                                durationMs,
                                status.getDescription());
            } else {
                log.atError()
                        .setCause(status.getCause())
                        .addKeyValue("rpc", method)
                        .addKeyValue("code", code)
                        .addKeyValue("durationMs", durationMs)
                        .log("RPC {} failed: {} in {} ms", method, code, durationMs);
            }
        }
    }
}
