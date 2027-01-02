package com.benjsicam.blog.platform.tracing;

import com.benjsicam.blog.platform.grpc.QuietCalls;
import io.micrometer.core.instrument.binder.grpc.GrpcClientObservationContext;
import io.micrometer.core.instrument.binder.grpc.GrpcServerObservationContext;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;

/**
 * Leaves the {@link QuietCalls quiet calls} out of the traces, on both ends, and everything done to
 * serve them (a database query, for instance), so that probes add nothing to the traces.
 *
 * <p>This is an observation predicate rather than a sampler, as the spans of the observations get
 * their names only once they end, after the sampler has decided.
 */
public final class QuietCallsObservationPredicate implements ObservationPredicate {

    @Override
    public boolean test(String name, Observation.Context context) {
        if (context instanceof GrpcServerObservationContext server) {
            return !QuietCalls.isQuiet(server.getFullMethodName());
        }
        if (context instanceof GrpcClientObservationContext client) {
            return !QuietCalls.isQuiet(client.getFullMethodName());
        }
        return !QuietCalls.isServing();
    }
}
