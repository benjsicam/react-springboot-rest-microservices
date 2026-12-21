package com.benjsicam.blog.gateway.http;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;

/**
 * The {@code code} of the errors clients see, for programs, with the HTTP status each is answered
 * with.
 */
@Schema(name = "ErrorCode", description = "What went wrong, for programs", enumAsRef = true)
public enum ErrorCode {
    BAD_REQUEST(HttpStatus.BAD_REQUEST),
    /**
     * An error the client caused that the gateway or a microservice explains, such as a wrong
     * password.
     */
    BAD_USER_INPUT(HttpStatus.BAD_REQUEST),
    CONFLICT(HttpStatus.CONFLICT),
    FORBIDDEN(HttpStatus.FORBIDDEN),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED),
    NOT_FOUND(HttpStatus.NOT_FOUND),
    PAYLOAD_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE);

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }

    /**
     * The code of an HTTP status that has no code of its own, such as a 404 for an unknown path.
     */
    public static ErrorCode of(int status) {
        for (ErrorCode code : values()) {
            if (code != BAD_USER_INPUT && code.status.value() == status) {
                return code;
            }
        }
        return status >= 500 ? INTERNAL_SERVER_ERROR : BAD_REQUEST;
    }
}
