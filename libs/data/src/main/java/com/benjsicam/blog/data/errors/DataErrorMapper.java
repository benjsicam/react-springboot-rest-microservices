package com.benjsicam.blog.data.errors;

import com.benjsicam.blog.data.cache.CacheUnavailableException;
import com.benjsicam.blog.data.query.InvalidQueryException;
import com.benjsicam.blog.platform.grpc.GrpcErrorMapper;
import io.grpc.Status;
import jakarta.persistence.OptimisticLockException;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.Optional;
import org.hibernate.StaleStateException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * The gRPC statuses of the errors a service that keeps records can end a call with: invalid queries
 * and data are INVALID_ARGUMENT, a missing record NOT_FOUND, a duplicate ALREADY_EXISTS, a
 * conflicting change ABORTED, and a database (or cache) that cannot be reached UNAVAILABLE.
 * Database errors are told apart by their SQLSTATE, wherever JDBC, Hibernate or Spring wrapped
 * them.
 */
public class DataErrorMapper implements GrpcErrorMapper {

    @Override
    public Optional<Status> map(Throwable error) {
        if (error instanceof InvalidQueryException) {
            return Optional.of(Status.INVALID_ARGUMENT.withDescription(error.getMessage()));
        }
        if (error instanceof InvalidDataException) {
            return invalidData();
        }
        if (error instanceof RecordNotFoundException) {
            return Optional.of(Status.NOT_FOUND.withDescription(ErrorMessages.RECORD_NOT_FOUND));
        }
        if (error instanceof CacheUnavailableException) {
            // A write that could not uncache what it changes did not happen, and can be retried
            return unavailable();
        }
        if (isConflict(error)) {
            return Optional.of(Status.ABORTED.withDescription(ErrorMessages.CONFLICTING_CHANGE));
        }

        SQLException sqlException = find(error, SQLException.class);
        if (sqlException != null && sqlException.getSQLState() != null) {
            Optional<Status> status = bySqlState(sqlException.getSQLState());
            if (status.isPresent()) {
                return status;
            }
        }
        if (isOutage(error)) {
            return unavailable();
        }
        return Optional.empty();
    }

    /**
     * The status of a database error, by its SQLSTATE
     * (https://www.postgresql.org/docs/current/errcodes-appendix.html).
     */
    static Optional<Status> bySqlState(String sqlState) {
        switch (sqlState) {
            case "23505":
                return Optional.of(
                        Status.ALREADY_EXISTS.withDescription(ErrorMessages.RECORD_EXISTS));
            case "23503":
                return Optional.of(
                        Status.FAILED_PRECONDITION.withDescription(
                                ErrorMessages.RELATED_RECORD_MISSING));
            case "23001":
                return Optional.of(
                        Status.FAILED_PRECONDITION.withDescription(
                                ErrorMessages.RELATION_VIOLATION));
            case "23502":
            case "23514":
                return invalidData();
            case "40001":
            case "40P01":
                return Optional.of(
                        Status.ABORTED.withDescription(ErrorMessages.CONFLICTING_CHANGE));
            case "53300":
            case "57014":
            case "57P01":
            case "57P02":
            case "57P03":
                return unavailable();
            default:
                break;
        }
        // Data exceptions (a value too long, out of range, or not of the
        // column's type) and connection exceptions
        if (sqlState.startsWith("22")) {
            return invalidData();
        }
        if (sqlState.startsWith("08")) {
            return unavailable();
        }
        return Optional.empty();
    }

    private static boolean isConflict(Throwable error) {
        return find(error, OptimisticLockingFailureException.class) != null
                || find(error, OptimisticLockException.class) != null
                || find(error, StaleStateException.class) != null;
    }

    private static boolean isOutage(Throwable error) {
        return find(error, CannotCreateTransactionException.class) != null
                || find(error, DataAccessResourceFailureException.class) != null
                || find(error, QueryTimeoutException.class) != null
                || find(error, SQLTransientConnectionException.class) != null
                || find(error, java.net.ConnectException.class) != null;
    }

    private static Optional<Status> invalidData() {
        return Optional.of(Status.INVALID_ARGUMENT.withDescription(ErrorMessages.INVALID_DATA));
    }

    private static Optional<Status> unavailable() {
        return Optional.of(Status.UNAVAILABLE.withDescription(ErrorMessages.SERVICE_UNAVAILABLE));
    }

    /** The error, or the first of its causes, of this type. */
    private static <T extends Throwable> T find(Throwable error, Class<T> type) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth < 20) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }
            current = current.getCause();
            depth++;
        }
        return null;
    }
}
