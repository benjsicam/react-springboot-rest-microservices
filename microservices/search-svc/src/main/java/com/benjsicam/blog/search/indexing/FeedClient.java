package com.benjsicam.blog.search.indexing;

import com.benjsicam.blog.proto.search.SearchChange;
import java.util.List;

/**
 * The search feed of a service whose records are searchable (see the SearchFeedService of
 * search.proto).
 */
public interface FeedClient {

    /**
     * The oldest changes not yet acknowledged, each with its record as it is now (none when it was
     * deleted).
     */
    List<SearchChange> listChanges(int pageSize);

    /** Takes changes off the feed, once they are indexed. */
    void ackChanges(List<Long> sequences);

    /** Queues a change of every record, and returns the sequence of the last one. */
    long queueReindex();
}
