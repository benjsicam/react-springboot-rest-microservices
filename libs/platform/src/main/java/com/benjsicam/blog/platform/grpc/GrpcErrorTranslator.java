package com.benjsicam.blog.platform.grpc;

import io.grpc.Status;
import io.grpc.StatusException;
import io.grpc.StatusRuntimeException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.grpc.server.exception.GrpcExceptionHandler;

/**
 * Turns any error a call ends with into the status the caller gets: a status the code chose stays
 * as it is, an error that a {@link GrpcErrorMapper} knows gets its status, and anything else is
 * INTERNAL, with a message that tells nothing of the service's internals. The original error stays
 * the status' cause, which is never sent, so that the call's log line can carry it (see {@link
 * GrpcServerCallInterceptor}).
 */
public class GrpcErrorTranslator implements GrpcExceptionHandler {

    /** The message of an error that the service did not expect. */
    public static final String INTERNAL_ERROR = "Internal error.";

    /**
     * The codes of errors that the caller made (rather than the service), logged as warnings,
     * without a stack.
     */
    public static final Set<Status.Code> CLIENT_ERRORS =
            Set.of(
                    Status.Code.CANCELLED,
                    Status.Code.INVALID_ARGUMENT,
                    Status.Code.NOT_FOUND,
                    Status.Code.ALREADY_EXISTS,
                    Status.Code.PERMISSION_DENIED,
                    Status.Code.FAILED_PRECONDITION,
                    Status.Code.ABORTED,
                    Status.Code.OUT_OF_RANGE,
                    Status.Code.UNAUTHENTICATED);

    private final List<GrpcErrorMapper> mappers;

    public GrpcErrorTranslator(List<GrpcErrorMapper> mappers) {
        this.mappers = List.copyOf(mappers);
    }

    /** The status for this error, with the error as its cause. */
    public Status toStatus(Throwable error) {
        if (error instanceof StatusRuntimeException exception) {
            return exception.getStatus().withCause(error);
        }
        if (error instanceof StatusException exception) {
            return exception.getStatus().withCause(error);
        }
        for (GrpcErrorMapper mapper : mappers) {
            Optional<Status> status = mapper.map(error);
            if (status.isPresent()) {
                return status.get().withCause(error);
            }
        }
        return Status.INTERNAL.withDescription(INTERNAL_ERROR).withCause(error);
    }

    @Override
    public StatusException handleException(Throwable error) {
        return toStatus(error).asException();
    }

    /** Whether a status is the caller's mistake rather than the service's. */
    public static boolean isClientError(Status status) {
        return CLIENT_ERRORS.contains(status.getCode());
    }
}
