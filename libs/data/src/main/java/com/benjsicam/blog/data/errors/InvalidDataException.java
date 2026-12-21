package com.benjsicam.blog.data.errors;

/**
 * A value that the database cannot hold or compare, such as an id that is not a UUID:
 * INVALID_ARGUMENT.
 */
public class InvalidDataException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InvalidDataException() {
        super(ErrorMessages.INVALID_DATA);
    }
}
