package com.benjsicam.blog.platform.grpc;

import java.time.Duration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.grpc.client.GlobalClientInterceptor;

/**
 * The gRPC client side of the services that call others: request ids and a default deadline on
 * every call.
 */
@AutoConfiguration
@ConditionalOnClass(
        name = "org.springframework.boot.grpc.client.autoconfigure.GrpcClientAutoConfiguration")
public class GrpcClientPlatformAutoConfiguration {

    /** How long a call to another service may take, unless the call sets its own deadline. */
    public static final String TIMEOUT_PROPERTY = "blog.grpc.client.timeout";

    /** The timeout of a call when {@value #TIMEOUT_PROPERTY} is not set. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

    @Bean
    @GlobalClientInterceptor
    @ConditionalOnMissingBean
    GrpcClientCallInterceptor grpcClientCallInterceptor(Environment environment) {
        Duration timeout =
                Binder.get(environment)
                        .bind(TIMEOUT_PROPERTY, Duration.class)
                        .orElse(DEFAULT_TIMEOUT);
        return new GrpcClientCallInterceptor(timeout);
    }
}
