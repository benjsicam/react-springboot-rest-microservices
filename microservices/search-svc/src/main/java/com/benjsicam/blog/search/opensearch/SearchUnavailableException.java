package com.benjsicam.blog.search.opensearch;

/**
 * A cluster that cannot be reached, is overloaded, or has no index yet (it is being created): a
 * failure to retry, rather than a bug, which the callers of search-svc see as UNAVAILABLE.
 */
public class SearchUnavailableException extends RuntimeException {

    public SearchUnavailableException(Throwable reason) {
        super("opensearch: unavailable: " + reason.getMessage(), reason);
    }

    /**
     * Whether an error is an answer of this status, or an unavailability that such an answer
     * caused.
     */
    public static boolean isStatus(Throwable error, int status) {
        if (error instanceof OpenSearchStatusException answer) {
            return answer.status() == status;
        }
        return error instanceof SearchUnavailableException && isStatus(error.getCause(), status);
    }

    /**
     * An error as the callers of search-svc see it: unavailable, unless OpenSearch refused the
     * request itself (a request that is wrong, which a retry does not fix).
     */
    public static RuntimeException unavailable(RuntimeException error) {
        if (error instanceof OpenSearchStatusException answer
                && answer.status() != 404
                && answer.status() != 429
                && answer.status() < 500) {
            return answer;
        }
        return error instanceof SearchUnavailableException
                ? error
                : new SearchUnavailableException(error);
    }
}
