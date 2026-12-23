package com.benjsicam.blog.gateway.http;

import java.util.List;
import java.util.Map;

/**
 * An error the client caused, shown to it as it is: its HTTP status comes from its code, and {@code
 * headers} are added to the response (Retry-After, for one). The message is one text, or one per
 * invalid field.
 */
public class ApiError extends RuntimeException {

    private final ErrorCode code;
    private final transient Object body;
    private final transient Map<String, String> headers;

    public ApiError(ErrorCode code, String message) {
        this(code, message, Map.of());
    }

    public ApiError(ErrorCode code, String message, Map<String, String> headers) {
        super(message, null, false, false);
        this.code = code;
        this.body = message;
        this.headers = Map.copyOf(headers);
    }

    public ApiError(ErrorCode code, List<String> messages) {
        super(String.join("; ", messages), null, false, false);
        this.code = code;
        this.body = List.copyOf(messages);
        this.headers = Map.of();
    }

    /** An error caused by what the client sent, explained by the gateway or a microservice. */
    public static ApiError userInput(String message) {
        return new ApiError(ErrorCode.BAD_USER_INPUT, message);
    }

    /** Invalid parameters or a body of the wrong shape, one message per problem. */
    public static ApiError badRequest(List<String> messages) {
        return new ApiError(ErrorCode.BAD_REQUEST, messages);
    }

    /** A record that does not exist (or is not the caller's). */
    public static ApiError notFound() {
        return new ApiError(ErrorCode.NOT_FOUND, ErrorMessages.RECORD_NOT_FOUND);
    }

    public static ApiError unauthenticated() {
        return new ApiError(ErrorCode.UNAUTHENTICATED, ErrorMessages.UNAUTHORIZED);
    }

    public ErrorCode code() {
        return code;
    }

    public Map<String, String> headers() {
        return headers;
    }

    /** The body of the error response. */
    public ErrorBody toBody() {
        return new ErrorBody(code.status().value(), code, body, null);
    }
}
