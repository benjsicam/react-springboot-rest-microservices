package com.benjsicam.blog.search;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

/**
 * The messages of the errors that search-svc answers with: safe to show to users, the same in every
 * implementation.
 */
public final class ErrorMessages {

    public static final String INVALID_QUERY = "The query must be 1 to 200 characters.";
    public static final String INVALID_TYPE = "Unknown record type.";
    public static final String INVALID_AUTHOR = "The author must be a user id.";
    public static final String INVALID_PAGE_SIZE = "The page size must be between 1 and 50.";
    public static final String INVALID_CURSOR = "Invalid cursor.";
    public static final String INVALID_DATE = "from and to must be ISO 8601 dates.";
    public static final String INVALID_RANGE = "from must be before to.";
    public static final String UNAVAILABLE = "Search is unavailable.";

    private ErrorMessages() {}

    /** An INVALID_ARGUMENT error, with a message for the user. */
    public static StatusRuntimeException invalidArgument(String message) {
        return Status.INVALID_ARGUMENT.withDescription(message).asRuntimeException();
    }
}
