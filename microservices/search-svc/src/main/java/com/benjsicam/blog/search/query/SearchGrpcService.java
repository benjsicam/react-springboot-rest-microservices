package com.benjsicam.blog.search.query;

import com.benjsicam.blog.proto.search.SearchInput;
import com.benjsicam.blog.proto.search.SearchPayload;
import com.benjsicam.blog.proto.search.SearchServiceGrpc;
import com.benjsicam.blog.search.opensearch.SearchIndex;
import io.grpc.stub.StreamObserver;
import org.springframework.grpc.server.service.GrpcService;

/**
 * The SearchService: a page of the posts, comments and users (by name) that a query finds and the viewer may see (see
 * {@link SearchRequests}). An index that cannot be searched (OpenSearch down, or the index not created yet) is
 * UNAVAILABLE.
 */
@GrpcService
public class SearchGrpcService extends SearchServiceGrpc.SearchServiceImplBase {

    private final SearchIndex index;

    public SearchGrpcService(SearchIndex index) {
        this.index = index;
    }

    @Override
    public void search(SearchInput input, StreamObserver<SearchPayload> responses) {
        SearchQuery query = SearchQuery.parse(input);
        SearchPayload payload =
                SearchResults.of(
                        query, index.cluster().search(SearchRequests.of(query, index.alias())));
        responses.onNext(payload);
        responses.onCompleted();
    }
}
