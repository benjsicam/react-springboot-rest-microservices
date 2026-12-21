package com.benjsicam.blog.platform.grpc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.benjsicam.blog.platform.RequestIds;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.health.v1.HealthGrpc;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

class GrpcServerCallInterceptorTest {

    private final List<String> seen = new ArrayList<>();
    private final List<String> tagged = new ArrayList<>();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void start() throws Exception {
        GrpcErrorTranslator translator =
                new GrpcErrorTranslator(
                        List.of(error ->
                                error instanceof IllegalArgumentException
                                        ? Optional.of(
                                                Status.INVALID_ARGUMENT.withDescription(
                                                        error.getMessage()))
                                        : Optional.empty()));
        GrpcServerCallInterceptor interceptor =
                new GrpcServerCallInterceptor(
                        translator,
                        Set.of(HealthGrpc.getWatchMethod().getFullMethodName()),
                        tagged::add);
        String name = InProcessServerBuilder.generateName();
        server =
                InProcessServerBuilder.forName(name)
                        .directExecutor()
                        .addService(ServerInterceptors.intercept(new TestService(), interceptor))
                        .build()
                        .start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();

        Logger logger = (Logger) LoggerFactory.getLogger(GrpcServerCallInterceptor.class);
        logger.setLevel(Level.DEBUG);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void stop() {
        ((Logger) LoggerFactory.getLogger(GrpcServerCallInterceptor.class)).detachAppender(logs);
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void runsTheCallWithTheCallersRequestIdAndUser() {
        Metadata headers = new Metadata();
        headers.put(GrpcMetadataKeys.REQUEST_ID, "req-1");
        headers.put(GrpcMetadataKeys.USER, "user-1");

        HealthCheckResponse response = stub(headers).check(request("ok"));

        assertThat(response.getStatus()).isEqualTo(ServingStatus.SERVING);
        assertThat(seen).containsExactly("mdc=req-1", "context=req-1", "user=user-1");
        assertThat(tagged).containsExactly("req-1");
        assertThat(MDC.get(RequestIds.MDC_KEY)).isNull();
        ILoggingEvent line = logs.list.getLast();
        assertThat(line.getLevel()).isEqualTo(Level.INFO);
        assertThat(line.getFormattedMessage())
                .startsWith("RPC grpc.health.v1.Health/Check completed: OK in ");
        assertThat(line.getMDCPropertyMap()).containsEntry(RequestIds.MDC_KEY, "req-1");
    }

    @Test
    void makesARequestIdWhenTheCallerSentNoneOrAnUnusableOne() {
        Metadata headers = new Metadata();
        headers.put(GrpcMetadataKeys.REQUEST_ID, "not usable");

        stub(headers).check(request("ok"));

        assertThat(seen.getFirst()).startsWith("mdc=").doesNotContain("not usable");
        assertThat(seen).contains("user=");
    }

    @Test
    void logsQuietMethodsAtDebugLevel() {
        stub(new Metadata()).watch(request("ok")).forEachRemaining(response -> {});

        assertThat(logs.list.getLast().getLevel()).isEqualTo(Level.DEBUG);
    }

    @Test
    void keepsTheStatusAServiceChoseAndLogsItAsAWarning() {
        assertThatThrownBy(() -> stub(new Metadata()).check(request("missing")))
                .isInstanceOfSatisfying(
                        StatusRuntimeException.class,
                        error -> {
                            assertThat(error.getStatus().getCode())
                                    .isEqualTo(Status.Code.NOT_FOUND);
                            assertThat(error.getStatus().getDescription())
                                    .isEqualTo("Record not found.");
                        });

        ILoggingEvent line = logs.list.getLast();
        assertThat(line.getLevel()).isEqualTo(Level.WARN);
        assertThat(line.getFormattedMessage()).contains("NOT_FOUND").contains("Record not found.");
        assertThat(line.getThrowableProxy()).isNull();
    }

    @Test
    void givesKnownErrorsTheirStatus() {
        assertThatThrownBy(() -> stub(new Metadata()).check(request("bad")))
                .isInstanceOfSatisfying(
                        StatusRuntimeException.class,
                        error -> {
                            assertThat(error.getStatus().getCode())
                                    .isEqualTo(Status.Code.INVALID_ARGUMENT);
                            assertThat(error.getStatus().getDescription()).isEqualTo("Bad input.");
                        });
    }

    @Test
    void hidesUnexpectedErrorsAndLogsThemWithTheirStack() {
        assertThatThrownBy(() -> stub(new Metadata()).check(request("boom")))
                .isInstanceOfSatisfying(
                        StatusRuntimeException.class,
                        error -> {
                            assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.INTERNAL);
                            assertThat(error.getStatus().getDescription())
                                    .isEqualTo(GrpcErrorTranslator.INTERNAL_ERROR);
                        });

        ILoggingEvent line = logs.list.getLast();
        assertThat(line.getLevel()).isEqualTo(Level.ERROR);
        assertThat(line.getThrowableProxy().getMessage()).isEqualTo("db-1.internal refused");
    }

    @Test
    void translatesAnErrorThatAnotherLayerTurnedIntoUnknown() {
        assertThatThrownBy(() -> stub(new Metadata()).check(request("unknown")))
                .isInstanceOfSatisfying(
                        StatusRuntimeException.class,
                        error ->
                                assertThat(error.getStatus().getCode())
                                        .isEqualTo(Status.Code.INVALID_ARGUMENT));
    }

    @Test
    void logsAnErrorThrownAfterTheCallEnded() {
        HealthCheckResponse response = stub(new Metadata()).check(request("late"));

        assertThat(response.getStatus()).isEqualTo(ServingStatus.SERVING);
        assertThat(logs.list.getLast().getFormattedMessage()).contains("failed after it ended");
    }

    private HealthGrpc.HealthBlockingStub stub(Metadata headers) {
        return HealthGrpc.newBlockingStub(channel)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
    }

    private static HealthCheckRequest request(String service) {
        return HealthCheckRequest.newBuilder().setService(service).build();
    }

    private final class TestService extends HealthGrpc.HealthImplBase {

        @Override
        public void check(
                HealthCheckRequest request, StreamObserver<HealthCheckResponse> observer) {
            switch (request.getService()) {
                case "missing" ->
                        throw Status.NOT_FOUND
                                .withDescription("Record not found.")
                                .asRuntimeException();
                case "bad" -> throw new IllegalArgumentException("Bad input.");
                case "boom" -> throw new IllegalStateException("db-1.internal refused");
                case "unknown" ->
                        observer.onError(
                                Status.UNKNOWN
                                        .withCause(new IllegalArgumentException("Bad."))
                                        .asRuntimeException());
                case "late" -> {
                    observer.onNext(serving());
                    observer.onCompleted();
                    throw new IllegalStateException("after the end");
                }
                default -> {
                    seen.add("mdc=" + MDC.get(RequestIds.MDC_KEY));
                    seen.add("context=" + GrpcMetadataKeys.REQUEST_ID_CONTEXT.get());
                    seen.add("user=" + GrpcMetadataKeys.USER_CONTEXT.get());
                    observer.onNext(serving());
                    observer.onCompleted();
                }
            }
        }

        @Override
        public void watch(
                HealthCheckRequest request, StreamObserver<HealthCheckResponse> observer) {
            observer.onNext(serving());
            observer.onCompleted();
        }

        private static HealthCheckResponse serving() {
            return HealthCheckResponse.newBuilder().setStatus(ServingStatus.SERVING).build();
        }
    }
}
