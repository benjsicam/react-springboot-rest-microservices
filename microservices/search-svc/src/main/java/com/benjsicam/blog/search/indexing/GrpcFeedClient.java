package com.benjsicam.blog.search.indexing;

import com.benjsicam.blog.proto.search.AckChangesInput;
import com.benjsicam.blog.proto.search.ListChangesInput;
import com.benjsicam.blog.proto.search.QueueReindexInput;
import com.benjsicam.blog.proto.search.SearchChange;
import com.benjsicam.blog.proto.search.SearchFeedServiceGrpc.SearchFeedServiceBlockingStub;
import java.time.Duration;
import java.util.List;

/** A feed, over gRPC. */
public class GrpcFeedClient implements FeedClient {

    /** How long a call may take: a reindex queues every record of a service in one statement. */
    public static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final SearchFeedServiceBlockingStub feed;

    public GrpcFeedClient(SearchFeedServiceBlockingStub feed) {
        this.feed = feed;
    }

    @Override
    public List<SearchChange> listChanges(int pageSize) {
        return withDeadline()
                .listChanges(ListChangesInput.newBuilder().setPageSize(pageSize).build())
                .getChangesList();
    }

    @Override
    public void ackChanges(List<Long> sequences) {
        withDeadline().ackChanges(AckChangesInput.newBuilder().addAllSequences(sequences).build());
    }

    @Override
    public long queueReindex() {
        return withDeadline()
                .queueReindex(QueueReindexInput.getDefaultInstance())
                .getLastSequence();
    }

    private SearchFeedServiceBlockingStub withDeadline() {
        return feed.withDeadlineAfter(TIMEOUT);
    }
}
