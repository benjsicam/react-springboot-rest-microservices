package com.benjsicam.blog.platform.grpc;

import static org.assertj.core.api.Assertions.assertThat;

import io.grpc.BindableService;
import io.grpc.ServerServiceDefinition;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.stub.StreamObserver;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class GrpcHealthServiceTest {

    private final AtomicBoolean databaseUp = new AtomicBoolean(true);
    private final AtomicInteger lookups = new AtomicInteger();
    private final List<BindableService> services = new ArrayList<>();
    private final GrpcHealthService health =
            new GrpcHealthService(
                    List.of(databaseUp::get),
                    () -> {
                        lookups.incrementAndGet();
                        return services;
                    });

    GrpcHealthServiceTest() {
        services.add(() -> ServerServiceDefinition.builder("post.PostsService").build());
        services.add(health);
    }

    @Test
    void reportsReadinessForTheServerAndItsServices() {
        assertThat(health.statusOf("")).isEqualTo(ServingStatus.SERVING);
        assertThat(health.statusOf("post.PostsService")).isEqualTo(ServingStatus.SERVING);

        databaseUp.set(false);

        assertThat(health.statusOf("")).isEqualTo(ServingStatus.NOT_SERVING);
        assertThat(health.statusOf("post.PostsService")).isEqualTo(ServingStatus.NOT_SERVING);
    }

    @Test
    void reportsLivenessWithoutTheDependencies() {
        databaseUp.set(false);

        assertThat(health.statusOf(GrpcHealthService.LIVENESS)).isEqualTo(ServingStatus.SERVING);
    }

    @Test
    void doesNotKnowOtherServices() {
        assertThat(health.statusOf("comment.CommentsService"))
                .isEqualTo(ServingStatus.SERVICE_UNKNOWN);
        assertThat(health.statusOf("grpc.health.v1.Health"))
                .isEqualTo(ServingStatus.SERVICE_UNKNOWN);
    }

    @Test
    void readsTheServicesOnce() {
        health.statusOf("");
        health.statusOf("post.PostsService");

        assertThat(lookups).hasValue(1);
    }

    @Test
    void treatsAFailingCheckAsNotReady() {
        GrpcHealthService failing =
                new GrpcHealthService(
                        List.of(() -> {
                            throw new IllegalStateException("boom");
                        }),
                        List::of);

        assertThat(failing.statusOf("")).isEqualTo(ServingStatus.NOT_SERVING);
    }

    @Test
    void answersChecksAndWatchesOnce() {
        Recorder check = new Recorder();
        Recorder watch = new Recorder();

        health.check(HealthCheckRequest.newBuilder().setService("").build(), check);
        health.watch(HealthCheckRequest.newBuilder().setService("nope").build(), watch);

        assertThat(check.responses)
                .extracting(HealthCheckResponse::getStatus)
                .containsExactly(ServingStatus.SERVING);
        assertThat(check.completed).isTrue();
        assertThat(watch.responses)
                .extracting(HealthCheckResponse::getStatus)
                .containsExactly(ServingStatus.SERVICE_UNKNOWN);
        assertThat(watch.completed).isTrue();
    }

    private static final class Recorder implements StreamObserver<HealthCheckResponse> {
        private final List<HealthCheckResponse> responses = new ArrayList<>();
        private boolean completed;

        @Override
        public void onNext(HealthCheckResponse value) {
            responses.add(value);
        }

        @Override
        public void onError(Throwable error) {
            throw new AssertionError(error);
        }

        @Override
        public void onCompleted() {
            completed = true;
        }
    }
}
