package com.benjsicam.blog.platform.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.platform.grpc.GrpcErrorTranslator;
import com.benjsicam.blog.platform.grpc.GrpcServerCallInterceptor;
import com.benjsicam.blog.platform.grpc.QuietCalls;
import io.grpc.CallOptions;
import io.grpc.ClientInterceptors;
import io.grpc.ManagedChannel;
import io.grpc.MethodDescriptor;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.ServerServiceDefinition;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.health.v1.HealthGrpc;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.ServerCalls;
import io.micrometer.core.instrument.binder.grpc.GrpcClientObservationContext;
import io.micrometer.core.instrument.binder.grpc.GrpcServerObservationContext;
import io.micrometer.core.instrument.binder.grpc.ObservationGrpcClientInterceptor;
import io.micrometer.core.instrument.binder.grpc.ObservationGrpcServerInterceptor;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class QuietCallsObservationPredicateTest {

    /** A method that no probe calls, served like the health check. */
    private static final MethodDescriptor<HealthCheckRequest, HealthCheckResponse> ECHO =
            HealthGrpc.getCheckMethod().toBuilder().setFullMethodName("test.Echo/check").build();

    private final List<String> observed = new CopyOnWriteArrayList<>();
    private final ObservationRegistry registry = ObservationRegistry.create();
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void start() throws Exception {
        registry.observationConfig()
                .observationPredicate(new QuietCallsObservationPredicate())
                .observationHandler(new Recorder());

        ServerCalls.UnaryMethod<HealthCheckRequest, HealthCheckResponse> serve =
                (request, responses) -> {
                    // What serving a call does, a database query for instance, is observed too
                    Observation.createNotStarted("jdbc.query", registry).observe(() -> {});
                    responses.onNext(
                            HealthCheckResponse.newBuilder()
                                    .setStatus(ServingStatus.SERVING)
                                    .build());
                    responses.onCompleted();
                };
        ServerServiceDefinition health =
                ServerServiceDefinition.builder(HealthGrpc.SERVICE_NAME)
                        .addMethod(HealthGrpc.getCheckMethod(), ServerCalls.asyncUnaryCall(serve))
                        .build();
        ServerServiceDefinition echo =
                ServerServiceDefinition.builder("test.Echo")
                        .addMethod(ECHO, ServerCalls.asyncUnaryCall(serve))
                        .build();
        GrpcServerCallInterceptor calls =
                new GrpcServerCallInterceptor(
                        new GrpcErrorTranslator(List.of()), QuietCalls.METHODS, requestId -> {});
        ObservationGrpcServerInterceptor observations =
                new ObservationGrpcServerInterceptor(registry);

        String name = InProcessServerBuilder.generateName();
        server =
                InProcessServerBuilder.forName(name)
                        .directExecutor()
                        // The last interceptor runs first: the observation is the outermost
                        .addService(ServerInterceptors.intercept(health, calls, observations))
                        .addService(ServerInterceptors.intercept(echo, calls, observations))
                        .build()
                        .start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();
    }

    @AfterEach
    void stop() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void leavesOutTheHealthChecksOnBothEndsAndWhatServingThemDoes() {
        call(HealthGrpc.getCheckMethod());

        assertThat(observed).isEmpty();
    }

    @Test
    void observesEveryOtherCallAndWhatServingItDoes() {
        call(ECHO);

        assertThat(observed)
                .containsExactly("client test.Echo/check", "server test.Echo/check", "jdbc.query");
    }

    @Test
    void leavesOutTheFeedReadsAndObservesAnythingOutsideAQuietCall() {
        QuietCallsObservationPredicate predicate = new QuietCallsObservationPredicate();
        GrpcClientObservationContext feedRead = new GrpcClientObservationContext((m, k, v) -> {});
        feedRead.setFullMethodName("search.SearchFeedService/listChanges");
        GrpcServerObservationContext served = new GrpcServerObservationContext((m, k) -> null);
        served.setFullMethodName("search.SearchFeedService/listChanges");

        assertThat(predicate.test("grpc.client", feedRead)).isFalse();
        assertThat(predicate.test("grpc.server", served)).isFalse();
        assertThat(predicate.test("http.server.requests", new Observation.Context())).isTrue();
    }

    private void call(MethodDescriptor<HealthCheckRequest, HealthCheckResponse> method) {
        HealthCheckResponse response =
                ClientCalls.blockingUnaryCall(
                        ClientInterceptors.intercept(
                                channel, new ObservationGrpcClientInterceptor(registry)),
                        method,
                        CallOptions.DEFAULT,
                        HealthCheckRequest.getDefaultInstance());
        assertThat(response.getStatus()).isEqualTo(ServingStatus.SERVING);
    }

    /** Notes each observation that starts. */
    private final class Recorder implements ObservationHandler<Observation.Context> {

        @Override
        public void onStart(Observation.Context context) {
            if (context instanceof GrpcServerObservationContext server) {
                observed.add("server " + server.getFullMethodName());
            } else if (context instanceof GrpcClientObservationContext client) {
                observed.add("client " + client.getFullMethodName());
            } else {
                observed.add(context.getName());
            }
        }

        @Override
        public boolean supportsContext(Observation.Context context) {
            return true;
        }
    }
}
