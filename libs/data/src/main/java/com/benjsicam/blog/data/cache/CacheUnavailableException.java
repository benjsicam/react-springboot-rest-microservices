package com.benjsicam.blog.data.cache;

import com.benjsicam.blog.data.errors.ErrorMessages;

/**
 * A write that must uncache the records it changes, and cannot because the cache cannot be reached. The write did not
 * happen, and can be retried: UNAVAILABLE.
 */
public class CacheUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public CacheUnavailableException(Throwable cause) {
        super(ErrorMessages.CACHE_UNAVAILABLE, cause);
    }
}
