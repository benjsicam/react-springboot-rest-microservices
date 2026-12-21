package com.benjsicam.blog.platform.grpc;

/**
 * Whether a dependency the service cannot serve without (its database, OpenSearch) answers. The
 * gRPC health check reports the service ready only when every check passes (see {@link
 * GrpcHealthService}).
 */
@FunctionalInterface
public interface ReadinessCheck {

    /** Whether the dependency answers. Never throws: a failure is {@code false}. */
    boolean isReady();
}
