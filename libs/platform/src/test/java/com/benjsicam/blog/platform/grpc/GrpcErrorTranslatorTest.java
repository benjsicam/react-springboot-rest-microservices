package com.benjsicam.blog.platform.grpc;

import static org.assertj.core.api.Assertions.assertThat;

import io.grpc.Status;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class GrpcErrorTranslatorTest {

    private final GrpcErrorTranslator translator =
            new GrpcErrorTranslator(
                    List.of(error ->
                            error instanceof IllegalArgumentException
                                    ? Optional.of(
                                            Status.INVALID_ARGUMENT.withDescription(
                                                    error.getMessage()))
                                    : Optional.empty()));

    @Test
    void keepsTheStatusTheCodeChose() {
        Status status =
                translator.toStatus(
                        Status.NOT_FOUND.withDescription("Record not found.").asRuntimeException());

        assertThat(status.getCode()).isEqualTo(Status.Code.NOT_FOUND);
        assertThat(status.getDescription()).isEqualTo("Record not found.");
    }

    @Test
    void keepsTheStatusOfACheckedStatusException() {
        Status status = translator.toStatus(Status.ABORTED.withDescription("Again.").asException());

        assertThat(status.getCode()).isEqualTo(Status.Code.ABORTED);
    }

    @Test
    void asksTheMappers() {
        IllegalArgumentException error = new IllegalArgumentException("Bad.");
        Status status = translator.toStatus(error);

        assertThat(status.getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(status.getDescription()).isEqualTo("Bad.");
        assertThat(status.getCause()).isSameAs(error);
    }

    @Test
    void hidesUnexpectedErrors() {
        IllegalStateException error =
                new IllegalStateException("connection to db-1.internal:5432 refused");

        Status status = translator.handleException(error).getStatus();

        assertThat(status.getCode()).isEqualTo(Status.Code.INTERNAL);
        assertThat(status.getDescription()).isEqualTo(GrpcErrorTranslator.INTERNAL_ERROR);
        assertThat(status.getCause()).isSameAs(error);
    }

    @Test
    void tellsClientErrorsApart() {
        assertThat(GrpcErrorTranslator.isClientError(Status.INVALID_ARGUMENT)).isTrue();
        assertThat(GrpcErrorTranslator.isClientError(Status.NOT_FOUND)).isTrue();
        assertThat(GrpcErrorTranslator.isClientError(Status.INTERNAL)).isFalse();
        assertThat(GrpcErrorTranslator.isClientError(Status.UNAVAILABLE)).isFalse();
    }
}
