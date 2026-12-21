package com.benjsicam.blog.platform.tracing;

import io.micrometer.core.instrument.binder.grpc.GrpcServerObservationContext;
import io.micrometer.observation.ObservationPredicate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;

/** What every service leaves out of its traces: the {@link QuietCallsObservationPredicate}. */
@AutoConfiguration
@ConditionalOnClass({ObservationPredicate.class, GrpcServerObservationContext.class})
public class TracingPlatformAutoConfiguration {

    @Bean
    QuietCallsObservationPredicate quietCallsObservationPredicate() {
        return new QuietCallsObservationPredicate();
    }
}
