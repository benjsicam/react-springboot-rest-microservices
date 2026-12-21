package com.benjsicam.blog.search;

import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchChange;
import com.benjsicam.blog.proto.search.SearchDocument;
import com.benjsicam.blog.search.indexing.Feed;
import com.benjsicam.blog.search.indexing.FeedClient;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A search feed in memory, as a service's outbox keeps it: each change queues the record's id, and a listed change
 * carries the record as it is now.
 */
public class InMemoryFeed implements FeedClient {

    private final RecordType type;
    private final Map<String, SearchDocument> records = new LinkedHashMap<>();
    private final TreeMap<Long, String> outbox = new TreeMap<>();
    private long sequence;
    private RuntimeException failure;
    private int reindexes;

    public InMemoryFeed(RecordType type) {
        this.type = type;
    }

    public Feed feed() {
        return new Feed(type, this);
    }

    /** Creates or changes a record. */
    public synchronized void put(SearchDocument.Builder document) {
        SearchDocument record = document.setType(type).build();
        records.put(record.getId(), record);
        outbox.put(++sequence, record.getId());
    }

    /** Deletes a record. */
    public synchronized void delete(String id) {
        records.remove(id);
        outbox.put(++sequence, id);
    }

    /** Makes every call fail with this error, or none when null. */
    public synchronized void failWith(RuntimeException error) {
        this.failure = error;
    }

    /** Forgets every record and change. */
    public synchronized void clear() {
        records.clear();
        outbox.clear();
        failure = null;
        reindexes = 0;
    }

    /** Whether every change has been acknowledged. */
    public synchronized boolean isDrained() {
        return outbox.isEmpty();
    }

    /** The ids of the records whose changes have not been acknowledged. */
    public synchronized List<String> pending() {
        return List.copyOf(outbox.values());
    }

    public synchronized int reindexes() {
        return reindexes;
    }

    @Override
    public synchronized List<SearchChange> listChanges(int pageSize) {
        throwIfFailing();
        List<SearchChange> changes = new ArrayList<>();
        for (Map.Entry<Long, String> entry : outbox.entrySet()) {
            if (changes.size() == pageSize) {
                break;
            }
            SearchChange.Builder change =
                    SearchChange.newBuilder().setSequence(entry.getKey()).setId(entry.getValue());
            SearchDocument record = records.get(entry.getValue());
            if (record != null) {
                change.setDocument(record);
            }
            changes.add(change.build());
        }
        return changes;
    }

    @Override
    public synchronized void ackChanges(List<Long> sequences) {
        throwIfFailing();
        sequences.forEach(outbox::remove);
    }

    @Override
    public synchronized long queueReindex() {
        throwIfFailing();
        reindexes++;
        for (String id : records.keySet()) {
            outbox.put(++sequence, id);
        }
        return sequence;
    }

    private void throwIfFailing() {
        if (failure != null) {
            throw failure;
        }
    }
}
