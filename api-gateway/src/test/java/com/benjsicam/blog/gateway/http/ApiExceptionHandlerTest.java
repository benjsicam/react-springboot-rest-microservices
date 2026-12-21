package com.benjsicam.blog.gateway.http;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.gateway.testing.LogCapture;
import io.grpc.Status;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import tools.jackson.databind.exc.MismatchedInputException;

class ApiExceptionHandlerTest {

    private final ObservationRegistry observations = ObservationRegistry.create();
    private final ApiExceptionHandler handler = new ApiExceptionHandler(observations);
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/posts");
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final LogCapture logs = LogCapture.of(ApiExceptionHandler.class);

    {
        request.setAttribute(RequestTrackingFilter.REQUEST_ID_ATTRIBUTE, "req-1");
        observations.observationConfig().observationHandler(context -> true);
    }

    @AfterEach
    void closeLogs() {
        logs.close();
    }

    private static ErrorBody body(ErrorCode code, Object message) {
        return new ErrorBody(code.status().value(), code, message, null);
    }

    private static HttpMessageNotReadableException unreadable(Throwable cause) {
        HttpInputMessage input = new MockHttpInputMessage(new byte[0]);
        return new HttpMessageNotReadableException("Unreadable", cause, input);
    }

    @Test
    void showsAnApiErrorAsItIsWithItsHeaders() {
        ResponseEntity<ErrorBody> answer =
                handler.apiError(
                        new ApiError(
                                ErrorCode.TOO_MANY_REQUESTS,
                                "Slow down",
                                Map.of("Retry-After", "5")),
                        response);

        assertThat(answer.getStatusCode().value()).isEqualTo(429);
        assertThat(answer.getHeaders().getFirst("Retry-After")).isEqualTo("5");
        assertThat(answer.getBody()).isEqualTo(body(ErrorCode.TOO_MANY_REQUESTS, "Slow down"));
        assertThat(logs.entries()).isEmpty();
    }

    @Test
    void showsTheMessageOfAClientErrorOfAMicroservice() {
        ResponseEntity<ErrorBody> answer =
                handler.grpcError(
                        Status.PERMISSION_DENIED
                                .withDescription("You are not allowed to modify this post.")
                                .asRuntimeException(),
                        request,
                        response);

        assertThat(answer.getBody())
                .isEqualTo(body(ErrorCode.FORBIDDEN, "You are not allowed to modify this post."));
        assertThat(logs.entries()).isEmpty();
    }

    @Test
    void logsTheOriginalOfAMaskedErrorRecordsItOnTheRequestsSpanAndGivesTheClientTheRequestId() {
        var original =
                Status.UNAVAILABLE
                        .withDescription("No connection established")
                        .asRuntimeException();
        Observation observation = Observation.start("http.server.requests", observations);

        ResponseEntity<ErrorBody> answer;
        try (Observation.Scope scope = observation.openScope()) {
            answer = handler.grpcError(original, request, response);
        }

        assertThat(answer.getStatusCode().value()).isEqualTo(500);
        assertThat(answer.getBody())
                .isEqualTo(
                        new ErrorBody(
                                500,
                                ErrorCode.INTERNAL_SERVER_ERROR,
                                "Unexpected error.",
                                "req-1"));
        assertThat(logs.entries("Request failed"))
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.cause()).isSameAs(original);
                    assertThat(entry.keyValues()).containsEntry("url.path", "/posts");
                });
        assertThat(observation.getContext().getError()).isSameAs(original);
    }

    @Test
    void masksAServerErrorOfTheFramework() {
        ResponseEntity<ErrorBody> answer =
                handler.unexpected(new AsyncRequestTimeoutException(), request, response);

        assertThat(answer.getStatusCode().value()).isEqualTo(500);
        assertThat(answer.getBody().message()).isEqualTo("Unexpected error.");
        assertThat(logs.entries("Request failed")).hasSize(1);
    }

    @Test
    void showsAClientErrorOfTheFrameworkWithItsStatusAndHeaders() {
        ResponseEntity<ErrorBody> answer =
                handler.unexpected(
                        new HttpRequestMethodNotSupportedException("PUT", List.of("GET")),
                        request,
                        response);

        assertThat(answer.getStatusCode().value()).isEqualTo(405);
        assertThat(answer.getHeaders().getFirst(HttpHeaders.ALLOW)).isEqualTo("GET");
        assertThat(answer.getBody())
                .isEqualTo(body(ErrorCode.METHOD_NOT_ALLOWED, "Method 'PUT' is not supported."));
        assertThat(logs.entries()).isEmpty();
    }

    @Test
    void leavesAResponseThatHasStartedAloneSuchAsAnEventStream() {
        response.setCommitted(true);

        assertThat(handler.apiError(ApiError.notFound(), response)).isNull();
        assertThat(
                        handler.unexpected(
                                new HttpRequestMethodNotSupportedException("PUT"),
                                request,
                                response))
                .isNull();
        assertThat(handler.unexpected(new IllegalStateException("boom"), request, response))
                .isNull();
        // Still logged
        assertThat(logs.entries("Request failed")).hasSize(1);
    }

    @Test
    void namesAMissingParameter() {
        ResponseEntity<ErrorBody> answer =
                handler.missingParameter(
                        new MissingServletRequestParameterException("q", "String"), response);

        assertThat(answer.getBody())
                .isEqualTo(body(ErrorCode.BAD_REQUEST, List.of("q is required")));
    }

    @Test
    void answersABodyThatIsTooLargeNotJsonOrOfTheWrongShape() {
        assertThat(
                        handler.unreadableBody(
                                        unreadable(
                                                new BodySizeLimitFilter.PayloadTooLargeException()),
                                        response)
                                .getBody())
                .isEqualTo(
                        body(
                                ErrorCode.PAYLOAD_TOO_LARGE,
                                BodySizeLimitFilter.tooLarge().getMessage()));

        MismatchedInputException wrongShape =
                MismatchedInputException.from(null, Integer.class, "Not an integer");
        assertThat(
                        handler.unreadableBody(
                                        unreadable(new IllegalStateException(wrongShape)), response)
                                .getBody())
                .isEqualTo(body(ErrorCode.BAD_REQUEST, List.of("The body must be an integer")));

        assertThat(handler.unreadableBody(unreadable(null), response).getBody())
                .isEqualTo(
                        body(
                                ErrorCode.BAD_REQUEST,
                                List.of("The body is missing or not valid JSON.")));
    }

    @Test
    void answersNothingToAClientThatWentAway() {
        handler.clientGone();

        assertThat(response.isCommitted()).isFalse();
        assertThat(logs.entries()).isEmpty();
    }
}
