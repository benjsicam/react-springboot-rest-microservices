package com.benjsicam.blog.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.config.observation.SecurityObservationSettings;

class TracingConfigurationTest {

    private final TracingConfiguration configuration = new TracingConfiguration();

    @Test
    void leavesTheProbesRequestsOutOfTheTraces() {
        ObservationPredicate predicate = configuration.probeRequestsAreNotTraced();

        assertThat(predicate.test("http.server.requests", request("/healthz"))).isFalse();
        assertThat(predicate.test("http.server.requests", request("/readyz"))).isFalse();
        assertThat(predicate.test("http.server.requests", request("/posts"))).isTrue();
        assertThat(predicate.test("http.server.requests", request("/readyz/more"))).isTrue();
        assertThat(predicate.test("jdbc.query", new Observation.Context())).isTrue();
    }

    @Test
    void leavesSpringSecuritysStepsOutOfTheTraces() {
        SecurityObservationSettings settings = configuration.securityObservationSettings();

        assertThat(settings.shouldObserveRequests()).isFalse();
        assertThat(settings.shouldObserveAuthentications()).isFalse();
        assertThat(settings.shouldObserveAuthorizations()).isFalse();
    }

    private static ServerRequestObservationContext request(String path) {
        return new ServerRequestObservationContext(
                new MockHttpServletRequest("GET", path), new MockHttpServletResponse());
    }
}
