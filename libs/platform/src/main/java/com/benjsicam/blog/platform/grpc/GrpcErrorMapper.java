package com.benjsicam.blog.platform.grpc;

import io.grpc.Status;
import java.util.Optional;

/**
 * Gives the errors of one kind (database errors, for instance) the gRPC status the caller gets. A
 * service declares one as a bean; {@link GrpcErrorTranslator} asks each in turn.
 */
@FunctionalInterface
public interface GrpcErrorMapper {

    /** The status for this error, or empty when the error is not one this mapper knows. */
    Optional<Status> map(Throwable error);
}
