package com.benjsicam.blog.data.query;

/**
 * A query argument (where, orderBy, select or a cursor) that the service cannot run: INVALID_ARGUMENT, with a message
 * that says what is wrong without naming the service's internals.
 */
public class InvalidQueryException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InvalidQueryException(String message) {
        super(message);
    }
}
