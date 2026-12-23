package com.benjsicam.blog.platform.grpc;

import io.grpc.Context;
import io.grpc.health.v1.HealthGrpc;
import java.util.Set;

/**
 * The calls that the probes and search-svc make every few seconds, whatever users do: the health
 * checks that grpc_health_probe, the kubelet and the gateway's readiness check make, and
 * search-svc's reads of the search feed. They are logged at debug level when they succeed, and are
 * not traced, nor is anything done to serve them, as their spans would drown the traces that
 * matter.
 */
public final class QuietCalls {

    /** The full names of the quiet methods. */
    public static final Set<String> METHODS =
            Set.of(
                    HealthGrpc.getCheckMethod().getFullMethodName(),
                    HealthGrpc.getWatchMethod().getFullMethodName(),
                    "search.SearchFeedService/listChanges");

    /** Whether the call being served is a quiet one: {@link GrpcServerCallInterceptor} sets it. */
    static final Context.Key<Boolean> SERVING = Context.keyWithDefault("quiet-call", false);

    private QuietCalls() {}

    /** Whether the method of this full name is a quiet one. */
    public static boolean isQuiet(String fullMethodName) {
        return METHODS.contains(fullMethodName);
    }

    /** Whether the current thread is serving a quiet call. */
    public static boolean isServing() {
        return SERVING.get();
    }
}
