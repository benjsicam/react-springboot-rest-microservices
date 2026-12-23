package com.benjsicam.blog.gateway.grpc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.http.ErrorCode;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class GrpcErrorsTest {

    private static StatusRuntimeException failure(Status.Code code, String description) {
        return Status.fromCode(code).withDescription(description).asRuntimeException();
    }

    static Stream<Arguments> clientErrors() {
        return Stream.of(
                Arguments.of(
                        Status.Code.INVALID_ARGUMENT, ErrorCode.BAD_USER_INPUT, "Invalid where."),
                Arguments.of(Status.Code.NOT_FOUND, ErrorCode.NOT_FOUND, "Record not found."),
                Arguments.of(
                        Status.Code.PERMISSION_DENIED,
                        ErrorCode.FORBIDDEN,
                        "You are not allowed to modify this post."),
                Arguments.of(
                        Status.Code.ALREADY_EXISTS, ErrorCode.CONFLICT, "Record already exists."),
                Arguments.of(
                        Status.Code.FAILED_PRECONDITION,
                        ErrorCode.BAD_USER_INPUT,
                        "A related record does not exist."),
                Arguments.of(
                        Status.Code.ABORTED, ErrorCode.CONFLICT, "Conflicting change. Try again."));
    }

    @ParameterizedTest(name = "{0} is shown as {1}")
    @MethodSource("clientErrors")
    void showsTheMessageOfAClientErrorOfAMicroservice(
            Status.Code code, ErrorCode shown, String message) {
        Optional<ApiError> error = GrpcErrors.toClientError(failure(code, message));

        assertThat(error)
                .hasValueSatisfying(apiError -> {
                    assertThat(apiError.code()).isEqualTo(shown);
                    assertThat(apiError.getMessage()).isEqualTo(message);
                });
    }

    static Stream<Arguments> maskedErrors() {
        return Stream.of(
                Arguments.of("an error of the code", new IllegalStateException("boom")),
                Arguments.of(
                        "a status that is not a client error",
                        failure(Status.Code.INTERNAL, "boom")),
                Arguments.of(
                        "a client error without a message", failure(Status.Code.NOT_FOUND, "")),
                Arguments.of(
                        "a client error with no description",
                        Status.NOT_FOUND.asRuntimeException()),
                Arguments.of(
                        "a checked status exception that is not a client error",
                        Status.UNAVAILABLE.asException()));
    }

    @ParameterizedTest(name = "masks {0}")
    @MethodSource("maskedErrors")
    void masksAnyOtherError(String description, Throwable error) {
        assertThat(GrpcErrors.toClientError(error)).isEmpty();
    }

    @Test
    void tellsTheStatusOfAFailedCall() {
        assertThat(GrpcErrors.codeOf(failure(Status.Code.UNAVAILABLE, "down")))
                .isEqualTo(Status.Code.UNAVAILABLE);
        assertThat(GrpcErrors.codeOf(Status.DEADLINE_EXCEEDED.asException()))
                .isEqualTo(Status.Code.DEADLINE_EXCEEDED);
        assertThat(GrpcErrors.codeOf(new IllegalStateException())).isNull();
        assertThat(
                        GrpcErrors.hasCode(
                                failure(Status.Code.ABORTED, ""),
                                Status.Code.UNAVAILABLE,
                                Status.Code.ABORTED))
                .isTrue();
        assertThat(GrpcErrors.hasCode(new IllegalStateException(), Status.Code.UNKNOWN)).isFalse();
    }

    @Test
    void tellsNotFoundFromOtherErrors() {
        assertThat(GrpcErrors.isNotFound(failure(Status.Code.NOT_FOUND, "Record not found.")))
                .isTrue();
        assertThat(GrpcErrors.isNotFound(failure(Status.Code.UNAVAILABLE, ""))).isFalse();
        assertThat(GrpcErrors.isNotFound(null)).isFalse();
    }

    @Test
    void turnsNotFoundIntoNothingAndThrowsAnythingElse() {
        StatusRuntimeException unavailable = failure(Status.Code.UNAVAILABLE, "down");

        assertThat(GrpcErrors.ifFound(() -> "found")).contains("found");
        assertThat(
                        GrpcErrors.ifFound(() -> {
                            throw failure(Status.Code.NOT_FOUND, "Record not found.");
                        }))
                .isEmpty();
        assertThatThrownBy(() ->
                        GrpcErrors.ifFound(() -> {
                            throw unavailable;
                        }))
                .isSameAs(unavailable);
    }

    @Test
    void turnsADuplicateIntoTheReplacementAndThrowsAnythingElse() {
        ApiError taken = ApiError.userInput("Email already taken");
        StatusRuntimeException unavailable = failure(Status.Code.UNAVAILABLE, "down");

        assertThat(GrpcErrors.unlessAlreadyExists(() -> "written", taken)).isEqualTo("written");
        assertThatThrownBy(() ->
                        GrpcErrors.unlessAlreadyExists(
                                () -> {
                                    throw failure(
                                            Status.Code.ALREADY_EXISTS, "Record already exists.");
                                },
                                taken))
                .isSameAs(taken);
        assertThatThrownBy(() ->
                        GrpcErrors.unlessAlreadyExists(
                                () -> {
                                    throw unavailable;
                                },
                                taken))
                .isSameAs(unavailable);
    }
}
