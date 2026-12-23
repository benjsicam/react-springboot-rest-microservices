package com.benjsicam.blog.data.errors;

/** The record a call names does not exist: NOT_FOUND. */
public class RecordNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public RecordNotFoundException() {
        super(ErrorMessages.RECORD_NOT_FOUND);
    }
}
