package com.benjsicam.blog.platform.grpc;

import com.benjsicam.blog.platform.RequestIds;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.MDC;

/**
 * Sends the request id being handled (see {@link RequestIds}) with every call to another service,
 * and gives a call that has no deadline of its own the default one, so that a service that hangs
 * does not hold the caller forever.
 */
public class GrpcClientCallInterceptor implements ClientInterceptor {

    private final Duration timeout;

    public GrpcClientCallInterceptor(Duration timeout) {
        this.timeout = timeout;
    }

    @Override
    public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(
            MethodDescriptor<ReqT, RespT> method, CallOptions callOptions, Channel next) {
        CallOptions options =
                callOptions.getDeadline() == null
                        ? callOptions.withDeadlineAfter(timeout.toMillis(), TimeUnit.MILLISECONDS)
                        : callOptions;
        String requestId = currentRequestId();

        return new ForwardingClientCall.SimpleForwardingClientCall<ReqT, RespT>(
                next.newCall(method, options)) {
            @Override
            public void start(Listener<RespT> responseListener, Metadata headers) {
                if (requestId != null && !headers.containsKey(GrpcMetadataKeys.REQUEST_ID)) {
                    headers.put(GrpcMetadataKeys.REQUEST_ID, requestId);
                }
                super.start(responseListener, headers);
            }
        };
    }

    private static String currentRequestId() {
        String fromMdc = MDC.get(RequestIds.MDC_KEY);
        if (RequestIds.isValid(fromMdc)) {
            return fromMdc;
        }
        String fromContext = GrpcMetadataKeys.REQUEST_ID_CONTEXT.get();
        return RequestIds.isValid(fromContext) ? fromContext : null;
    }
}
