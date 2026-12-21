package com.benjsicam.blog.platform.grpc;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.platform.tracing.QuietCallsObservationPredicate;
import com.benjsicam.blog.platform.tracing.TracingPlatformAutoConfiguration;
import io.grpc.Status;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.grpc.server.autoconfigure.GrpcServerExecutorProvider;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class PlatformAutoConfigurationTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner()
                    .withConfiguration(
                            AutoConfigurations.of(
                                    GrpcServerPlatformAutoConfiguration.class,
                                    GrpcClientPlatformAutoConfiguration.class,
                                    TracingPlatformAutoConfiguration.class));

    @Test
    void setsUpTheServerAndClientSides() {
        runner.withBean(GrpcErrorMapper.class, () -> error -> Optional.of(Status.ABORTED))
                .withPropertyValues("blog.grpc.client.timeout=3s")
                .run(context -> {
                    assertThat(context).hasSingleBean(GrpcServerCallInterceptor.class);
                    assertThat(context).hasSingleBean(GrpcHealthService.class);
                    assertThat(context).hasSingleBean(GrpcClientCallInterceptor.class);
                    assertThat(context).hasSingleBean(QuietCallsObservationPredicate.class);
                    assertThat(context).doesNotHaveBean(GrpcServerExecutorProvider.class);
                    assertThat(
                                    context.getBean(GrpcErrorTranslator.class)
                                            .toStatus(new IllegalStateException())
                                            .getCode())
                            .isEqualTo(Status.Code.ABORTED);
                    assertThat(context.getBean(GrpcHealthService.class).statusOf(""))
                            .isEqualTo(io.grpc.health.v1.HealthCheckResponse.ServingStatus.SERVING);
                });
    }

    @Test
    void servesCallsOnVirtualThreadsWhenTheyAreOn() {
        runner.withPropertyValues("spring.threads.virtual.enabled=true")
                .run(context -> {
                    GrpcServerExecutorProvider provider =
                            context.getBean(GrpcServerExecutorProvider.class);
                    boolean[] virtual = new boolean[1];
                    Thread thread = Thread.ofVirtual().unstarted(() -> {});
                    assertThat(thread.isVirtual()).isTrue();
                    java.util.concurrent.ExecutorService executor =
                            (java.util.concurrent.ExecutorService) provider.getExecutor();
                    executor.submit(() -> virtual[0] = Thread.currentThread().isVirtual()).get();
                    executor.shutdown();
                    assertThat(virtual[0]).isTrue();
                });
    }
}
