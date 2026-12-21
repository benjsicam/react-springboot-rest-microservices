package com.benjsicam.blog.search;

import com.benjsicam.blog.platform.grpc.GrpcErrorMapper;
import com.benjsicam.blog.search.opensearch.SearchUnavailableException;
import io.grpc.Status;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * An OpenSearch that cannot be reached, is overloaded or has no index yet is UNAVAILABLE, a failure
 * to retry. Anything else is INTERNAL (see the platform's error translator), with a message that
 * tells nothing of the service's internals.
 */
@Component
public class SearchErrorMapper implements GrpcErrorMapper {

    @Override
    public Optional<Status> map(Throwable error) {
        if (error instanceof SearchUnavailableException) {
            return Optional.of(Status.UNAVAILABLE.withDescription(ErrorMessages.UNAVAILABLE));
        }
        return Optional.empty();
    }
}
