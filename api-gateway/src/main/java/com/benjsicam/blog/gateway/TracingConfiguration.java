package com.benjsicam.blog.gateway;

import com.benjsicam.blog.gateway.health.HealthController;
import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.security.config.observation.SecurityObservationSettings;

/**
 * What the gateway leaves out of its traces: the probes' requests, which would otherwise make up
 * most of them (the health checks that /readyz makes are left out by the platform's {@code
 * QuietCallsObservationPredicate}), and Spring Security's own steps, which would add four spans to
 * every request.
 */
@Configuration(proxyBeanMethods = false)
public class TracingConfiguration {

    @Bean
    ObservationPredicate probeRequestsAreNotTraced() {
        return (name, context) ->
                !(context instanceof ServerRequestObservationContext request
                        && HealthController.PROBE_PATHS.contains(
                                request.getCarrier().getRequestURI()));
    }

    @Bean
    SecurityObservationSettings securityObservationSettings() {
        return SecurityObservationSettings.noObservations();
    }
}
