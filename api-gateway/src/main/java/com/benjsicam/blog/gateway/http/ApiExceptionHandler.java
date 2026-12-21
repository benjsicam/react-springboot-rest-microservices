package com.benjsicam.blog.gateway.http;

import com.benjsicam.blog.gateway.grpc.GrpcErrors;
import io.grpc.StatusRuntimeException;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.core.JacksonException;

/**
 * Decides what clients see of an error. Errors the client caused (an {@link ApiError}, invalid
 * parameters or bodies, the framework's 4xx, and the client errors of the microservices) are shown
 * as they are. Anything else is replaced with "Unexpected error." and the id of the request, so
 * that internal details (gRPC, Redis, stack traces) do not reach clients but can be found in the
 * logs: the error is logged here, with its stack, and recorded on the request's span.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final ObservationRegistry observations;

    public ApiExceptionHandler(ObservationRegistry observations) {
        this.observations = observations;
    }

    @ExceptionHandler(ApiError.class)
    ResponseEntity<ErrorBody> apiError(ApiError error, HttpServletResponse response) {
        if (response.isCommitted()) {
            return null;
        }
        HttpHeaders headers = new HttpHeaders();
        error.headers().forEach(headers::set);
        return ResponseEntity.status(error.code().status()).headers(headers).body(error.toBody());
    }

    @ExceptionHandler(StatusRuntimeException.class)
    ResponseEntity<ErrorBody> grpcError(
            StatusRuntimeException error,
            HttpServletRequest request,
            HttpServletResponse response) {
        return GrpcErrors.toClientError(error)
                .map(clientError -> apiError(clientError, response))
                .orElseGet(() -> unexpected(error, request, response));
    }

    /**
     * Invalid query parameters (bound to a record) or an invalid body: one message per invalid
     * field.
     */
    @ExceptionHandler(BindException.class)
    ResponseEntity<ErrorBody> invalidInput(BindException error, HttpServletResponse response) {
        List<String> messages = error.getAllErrors().stream().map(ValidationMessages::of).toList();
        return apiError(ApiError.badRequest(messages), response);
    }

    /** An invalid path variable, such as an id that is not a UUID: its one message. */
    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ErrorBody> invalidArgument(
            HandlerMethodValidationException error, HttpServletResponse response) {
        List<String> messages = new ArrayList<>();
        error.getParameterValidationResults()
                .forEach(result ->
                        result.getResolvableErrors()
                                .forEach(resolvable ->
                                        messages.add(resolvable.getDefaultMessage())));
        if (messages.size() == 1) {
            return apiError(new ApiError(ErrorCode.BAD_REQUEST, messages.get(0)), response);
        }
        return apiError(ApiError.badRequest(messages), response);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ErrorBody> typeMismatch(
            MethodArgumentTypeMismatchException error, HttpServletResponse response) {
        String message =
                error.getName() + " " + ValidationMessages.expected(error.getRequiredType());
        return apiError(ApiError.badRequest(List.of(message)), response);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    ResponseEntity<ErrorBody> missingParameter(
            MissingServletRequestParameterException error, HttpServletResponse response) {
        return apiError(
                ApiError.badRequest(List.of(error.getParameterName() + " is required")), response);
    }

    /** A body that is too large, not JSON, or JSON of the wrong shape. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorBody> unreadableBody(
            HttpMessageNotReadableException error, HttpServletResponse response) {
        Throwable cause = error.getCause();
        while (cause != null) {
            if (cause instanceof BodySizeLimitFilter.PayloadTooLargeException) {
                return apiError(BodySizeLimitFilter.tooLarge(), response);
            }
            if (cause instanceof JacksonException jackson) {
                return apiError(
                        ApiError.badRequest(List.of(ValidationMessages.of(jackson, ""))), response);
            }
            cause = cause.getCause();
        }
        return apiError(
                ApiError.badRequest(List.of("The body is missing or not valid JSON.")), response);
    }

    /** An unknown path: NOT_FOUND, named as the router names it. */
    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ErrorBody> unknownPath(
            NoResourceFoundException error, HttpServletResponse response) {
        String message =
                "Route " + error.getHttpMethod() + ":/" + error.getResourcePath() + " not found";
        return apiError(new ApiError(ErrorCode.NOT_FOUND, message), response);
    }

    /**
     * The framework's other client errors (an unsupported method or media type, ...), with their
     * status.
     */
    private ResponseEntity<ErrorBody> frameworkError(
            ErrorResponse errorResponse, Exception error, HttpServletResponse response) {
        int status = errorResponse.getStatusCode().value();
        String detail = errorResponse.getBody().getDetail();
        String message = detail == null ? error.getMessage() : detail;
        ResponseEntity<ErrorBody> entity =
                apiError(new ApiError(ErrorCode.of(status), message), response);
        if (entity == null) {
            return null;
        }
        return ResponseEntity.status(status)
                .headers(errorResponse.getHeaders())
                .body(entity.getBody());
    }

    /** The client went away, as from an event stream: there is no one left to answer. */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    void clientGone() {
        // Nothing to answer
    }

    /**
     * Any other error: the framework's client errors with their status, else a 500 that is logged.
     */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorBody> unexpected(
            Exception error, HttpServletRequest request, HttpServletResponse response) {
        if (error instanceof ErrorResponse errorResponse
                && errorResponse.getStatusCode().is4xxClientError()) {
            return frameworkError(errorResponse, error, response);
        }
        log.atError()
                .setCause(error)
                .addKeyValue("url.path", request.getRequestURI())
                .log("Request failed");
        Observation observation = observations.getCurrentObservation();
        if (observation != null) {
            observation.error(error);
        }
        if (response.isCommitted()) {
            return null;
        }
        Object requestId = request.getAttribute(RequestTrackingFilter.REQUEST_ID_ATTRIBUTE);
        ErrorBody body =
                new ErrorBody(
                        ErrorCode.INTERNAL_SERVER_ERROR.status().value(),
                        ErrorCode.INTERNAL_SERVER_ERROR,
                        ErrorMessages.UNEXPECTED,
                        requestId instanceof String id ? id : null);
        return ResponseEntity.internalServerError().body(body);
    }
}
