package com.benjsicam.blog.gateway.grpc;

import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.http.ErrorCode;
import io.grpc.Status;
import io.grpc.StatusException;
import io.grpc.StatusRuntimeException;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.util.StringUtils;

/**
 * What the gateway makes of the errors of the microservices. Their answers to a client's mistake
 * (an invalid filter, a record that does not exist, another user's record, a duplicate, a
 * conflicting change) carry a message meant for the client, which is shown as it is; any other
 * failure is the gateway's own, logged and masked.
 */
public final class GrpcErrors {

    private static final Map<Status.Code, ErrorCode> CLIENT_ERRORS =
            Map.of(
                    Status.Code.INVALID_ARGUMENT, ErrorCode.BAD_USER_INPUT,
                    Status.Code.NOT_FOUND, ErrorCode.NOT_FOUND,
                    Status.Code.PERMISSION_DENIED, ErrorCode.FORBIDDEN,
                    Status.Code.ALREADY_EXISTS, ErrorCode.CONFLICT,
                    Status.Code.FAILED_PRECONDITION, ErrorCode.BAD_USER_INPUT,
                    Status.Code.ABORTED, ErrorCode.CONFLICT);

    private GrpcErrors() {}

    /** The status of a failed call, or {@code null} for an error that is not a gRPC call's. */
    public static Status.Code codeOf(Throwable error) {
        if (error instanceof StatusRuntimeException || error instanceof StatusException) {
            return Status.fromThrowable(error).getCode();
        }
        return null;
    }

    /** Whether an error is a failed call with one of these statuses. */
    public static boolean hasCode(Throwable error, Status.Code... codes) {
        Status.Code code = codeOf(error);
        for (Status.Code candidate : codes) {
            if (candidate == code) {
                return true;
            }
        }
        return false;
    }

    /** Whether an error is a microservice's answer that the record does not exist. */
    public static boolean isNotFound(Throwable error) {
        return hasCode(error, Status.Code.NOT_FOUND);
    }

    /**
     * The error to show the client for a microservice's answer to its mistake, if the error is one.
     */
    public static Optional<ApiError> toClientError(Throwable error) {
        Status.Code code = codeOf(error);
        ErrorCode shown = code == null ? null : CLIENT_ERRORS.get(code);
        String message = Status.fromThrowable(error).getDescription();
        if (shown == null || !StringUtils.hasText(message)) {
            return Optional.empty();
        }
        return Optional.of(new ApiError(shown, message));
    }

    /**
     * Makes a call whose record may not exist: the microservice's NOT_FOUND gives an empty answer,
     * and any other error (the microservice is down, times out, fails) goes through, to be logged
     * and answered as unexpected.
     */
    public static <T> Optional<T> ifFound(Supplier<T> call) {
        try {
            return Optional.of(call.get());
        } catch (StatusRuntimeException e) {
            if (isNotFound(e)) {
                return Optional.empty();
            }
            throw e;
        }
    }

    /**
     * Makes a write that a unique field may refuse (ALREADY_EXISTS, from the database's unique
     * index), and turns that refusal into {@code replacement}. The check before the write answers
     * most requests; this answers the ones that raced it.
     */
    public static <T> T unlessAlreadyExists(Supplier<T> call, ApiError replacement) {
        try {
            return call.get();
        } catch (StatusRuntimeException e) {
            if (hasCode(e, Status.Code.ALREADY_EXISTS)) {
                throw replacement;
            }
            throw e;
        }
    }
}
