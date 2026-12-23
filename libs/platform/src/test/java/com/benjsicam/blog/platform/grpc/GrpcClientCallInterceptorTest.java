package com.benjsicam.blog.platform.grpc;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.platform.RequestIds;
import io.grpc.Context;
import io.grpc.Deadline;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthGrpc;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class GrpcClientCallInterceptorTest {

    private Server server;
    private ManagedChannel channel;
    private volatile String requestId;
    private volatile Deadline deadline;

    @BeforeEach
    void start() throws Exception {
        String name = InProcessServerBuilder.generateName();
        ServerInterceptor capture =
                new ServerInterceptor() {
                    @Override
                    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
                            ServerCall<ReqT, RespT> call,
                            Metadata headers,
                            ServerCallHandler<ReqT, RespT> next) {
                        requestId = headers.get(GrpcMetadataKeys.REQUEST_ID);
                        deadline = Context.current().getDeadline();
                        return next.startCall(call, headers);
                    }
                };
        server =
                InProcessServerBuilder.forName(name)
                        .directExecutor()
                        .addService(
                                ServerInterceptors.intercept(
                                        new GrpcHealthService(List.of(), List::of), capture))
                        .build()
                        .start();
        channel =
                InProcessChannelBuilder.forName(name)
                        .directExecutor()
                        .intercept(new GrpcClientCallInterceptor(Duration.ofSeconds(10)))
                        .build();
    }

    @AfterEach
    void stop() {
        MDC.clear();
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void sendsTheRequestIdBeingHandled() {
        MDC.put(RequestIds.MDC_KEY, "req-7");

        HealthGrpc.newBlockingStub(channel).check(HealthCheckRequest.getDefaultInstance());

        assertThat(requestId).isEqualTo("req-7");
    }

    @Test
    void sendsTheRequestIdOfTheCallBeingServed() throws Exception {
        Context.current()
                .withValue(GrpcMetadataKeys.REQUEST_ID_CONTEXT, "req-8")
                .call(() ->
                        HealthGrpc.newBlockingStub(channel)
                                .check(HealthCheckRequest.getDefaultInstance()));

        assertThat(requestId).isEqualTo("req-8");
    }

    @Test
    void sendsNoRequestIdOutsideARequest() {
        HealthGrpc.newBlockingStub(channel).check(HealthCheckRequest.getDefaultInstance());

        assertThat(requestId).isNull();
    }

    @Test
    void givesCallsTheDefaultDeadline() {
        HealthGrpc.newBlockingStub(channel).check(HealthCheckRequest.getDefaultInstance());

        assertThat(deadline.timeRemaining(TimeUnit.SECONDS)).isBetween(8L, 10L);
    }

    @Test
    void keepsTheDeadlineACallSets() {
        HealthGrpc.newBlockingStub(channel)
                .withDeadlineAfter(30, TimeUnit.SECONDS)
                .check(HealthCheckRequest.getDefaultInstance());

        assertThat(deadline.timeRemaining(TimeUnit.SECONDS)).isBetween(28L, 30L);
    }
}
