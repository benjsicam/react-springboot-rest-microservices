package com.benjsicam.blog.platform.grpc;

import com.benjsicam.blog.platform.RequestIds;
import io.grpc.BindableService;
import io.grpc.health.v1.HealthGrpc;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnThreading;
import org.springframework.boot.grpc.server.autoconfigure.GrpcServerExecutorProvider;
import org.springframework.boot.thread.Threading;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.grpc.server.GlobalServerInterceptor;

/**
 * The gRPC server side of every microservice: call logging with request ids, error statuses, the
 * health service, and a virtual thread for each call.
 */
@AutoConfiguration(
        beforeName =
                "org.springframework.boot.grpc.server.autoconfigure.GrpcServerAutoConfiguration",
        afterName =
                "org.springframework.boot.micrometer.tracing.autoconfigure.MicrometerTracingAutoConfiguration")
@ConditionalOnClass(
        name = "org.springframework.boot.grpc.server.autoconfigure.GrpcServerAutoConfiguration")
public class GrpcServerPlatformAutoConfiguration {

    /**
     * The calls that probes and search-svc make every few seconds: logged at debug level when they
     * succeed.
     */
    public static final Set<String> QUIET_METHODS =
            Set.of(
                    HealthGrpc.getCheckMethod().getFullMethodName(),
                    HealthGrpc.getWatchMethod().getFullMethodName(),
                    "search.SearchFeedService/listChanges");

    // After the observation interceptor (order 0), so that the call's span is current when the
    // request id tags it
    private static final int CALL_INTERCEPTOR_ORDER = 10;

    @Bean
    @ConditionalOnMissingBean
    GrpcErrorTranslator grpcErrorTranslator(ObjectProvider<GrpcErrorMapper> mappers) {
        return new GrpcErrorTranslator(mappers.orderedStream().toList());
    }

    @Bean
    @GlobalServerInterceptor
    @Order(CALL_INTERCEPTOR_ORDER)
    GrpcServerCallInterceptor grpcServerCallInterceptor(
            GrpcErrorTranslator translator, ObjectProvider<RequestIdSpanTagger> spanTagger) {
        Consumer<String> tagger = spanTagger.getIfAvailable(() -> requestId -> {});
        return new GrpcServerCallInterceptor(translator, QUIET_METHODS, tagger);
    }

    @Bean
    @ConditionalOnMissingBean(HealthGrpc.HealthImplBase.class)
    GrpcHealthService grpcHealthService(
            ObjectProvider<ReadinessCheck> checks, ObjectProvider<BindableService> services) {
        return new GrpcHealthService(
                checks.orderedStream().toList(), () -> services.orderedStream().toList());
    }

    /**
     * Serves each call on a virtual thread, as the services block on the database while they serve.
     */
    @Bean
    @ConditionalOnThreading(Threading.VIRTUAL)
    @ConditionalOnMissingBean
    GrpcServerExecutorProvider grpcServerExecutorProvider() {
        return Executors::newVirtualThreadPerTaskExecutor;
    }

    /** Puts the request id on the span of the call, when the service traces its calls. */
    @FunctionalInterface
    public interface RequestIdSpanTagger extends Consumer<String> {}

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(Tracer.class)
    static class TracingConfiguration {

        @Bean
        @ConditionalOnBean(Tracer.class)
        RequestIdSpanTagger requestIdSpanTagger(Tracer tracer) {
            return requestId -> {
                Span span = tracer.currentSpan();
                if (span != null) {
                    span.tag(RequestIds.SPAN_ATTRIBUTE, requestId);
                }
            };
        }
    }
}
