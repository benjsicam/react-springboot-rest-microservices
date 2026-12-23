package com.benjsicam.blog.data.errors;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.data.cache.CacheUnavailableException;
import com.benjsicam.blog.data.query.InvalidQueryException;
import io.grpc.Status;
import jakarta.persistence.OptimisticLockException;
import java.net.ConnectException;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

class DataErrorMapperTest {

    private final DataErrorMapper mapper = new DataErrorMapper();

    @ParameterizedTest
    @CsvSource({
        "23505, ALREADY_EXISTS, Record already exists.",
        "23503, FAILED_PRECONDITION, A related record does not exist.",
        "23001, FAILED_PRECONDITION, The change would break a relation.",
        "23502, INVALID_ARGUMENT, Invalid data.",
        "23514, INVALID_ARGUMENT, Invalid data.",
        "22P02, INVALID_ARGUMENT, Invalid data.",
        "22001, INVALID_ARGUMENT, Invalid data.",
        "40001, ABORTED, Conflicting change. Try again.",
        "40P01, ABORTED, Conflicting change. Try again.",
        "08006, UNAVAILABLE, Service unavailable.",
        "53300, UNAVAILABLE, Service unavailable.",
        "57014, UNAVAILABLE, Service unavailable.",
        "57P01, UNAVAILABLE, Service unavailable."
    })
    void mapsDatabaseErrorsBySqlState(String sqlState, Status.Code code, String message) {
        SQLException cause =
                new SQLException("duplicate key value violates unique constraint", sqlState);
        Throwable wrapped =
                new DataIntegrityViolationException(
                        "could not execute statement",
                        new ConstraintViolationException("insert", cause, "users_email_key"));

        Status status = mapper.map(wrapped).orElseThrow();

        assertThat(status.getCode()).isEqualTo(code);
        assertThat(status.getDescription()).isEqualTo(message);
    }

    @Test
    void leavesUnknownErrorsAlone() {
        assertThat(mapper.map(new SQLException("syntax error", "42601"))).isEmpty();
        assertThat(mapper.map(new SQLException("no state"))).isEmpty();
        assertThat(mapper.map(new IllegalStateException("bug"))).isEmpty();
    }

    @Test
    void mapsTheServicesOwnErrors() {
        assertThat(code(new InvalidQueryException("Invalid cursor.")))
                .isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(
                        mapper.map(new InvalidQueryException("Invalid cursor."))
                                .orElseThrow()
                                .getDescription())
                .isEqualTo("Invalid cursor.");
        assertThat(code(new InvalidDataException())).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(code(new RecordNotFoundException())).isEqualTo(Status.Code.NOT_FOUND);
        assertThat(code(new CacheUnavailableException(new RuntimeException())))
                .isEqualTo(Status.Code.UNAVAILABLE);
    }

    @Test
    void mapsConflictsAndOutages() {
        assertThat(code(new OptimisticLockingFailureException("stale")))
                .isEqualTo(Status.Code.ABORTED);
        assertThat(code(new RuntimeException(new OptimisticLockException())))
                .isEqualTo(Status.Code.ABORTED);
        assertThat(code(new CannotCreateTransactionException("no connection")))
                .isEqualTo(Status.Code.UNAVAILABLE);
        assertThat(code(new SQLTransientConnectionException("pool timeout")))
                .isEqualTo(Status.Code.UNAVAILABLE);
        assertThat(code(new RuntimeException(new ConnectException("refused"))))
                .isEqualTo(Status.Code.UNAVAILABLE);
    }

    private Status.Code code(Throwable error) {
        return mapper.map(error).orElseThrow().getCode();
    }
}
