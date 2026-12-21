package com.benjsicam.blog.data.search;

import com.benjsicam.blog.proto.search.SearchChange;
import com.benjsicam.blog.proto.search.SearchDocument;
import io.grpc.Status;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * What a service whose records are searchable offers search-svc: the changes to its records that
 * the search index has yet to take, each with its record as it is now, and a reindex.
 *
 * <p>A trigger on the service's table queues the id of every record that changes in {@code
 * search_outbox}, in the change's own transaction (see the migration that creates it): a change
 * that commits is queued, and one that rolls back is not, so the index misses nothing even when
 * search-svc, OpenSearch or the network fails. search-svc reads the queue in order, indexes the
 * records, and only then takes their changes off it, so a change is indexed at least once.
 */
public class SearchFeed {

    /** The page size of listChanges when the caller sets none, and the most it may ask for. */
    public static final int DEFAULT_PAGE_SIZE = 100;

    public static final int MAX_PAGE_SIZE = 1000;

    private final JdbcClient jdbc;
    private final SearchSource source;
    private final String outbox;
    private final String table;

    /**
     * @param schema the schema of the service's tables, which queries name rather than rely on
     *     search_path
     */
    public SearchFeed(JdbcClient jdbc, SearchSource source, String schema) {
        this.jdbc = jdbc;
        this.source = source;
        this.outbox = qualified(schema, "search_outbox");
        this.table = qualified(schema, source.table());
    }

    /**
     * The oldest changes not yet acknowledged, each with its record as it is now (none when it was
     * deleted). The record is read after its change, so it is never older than the change: a change
     * that a later one overtook is indexed with the later record, which the later change then
     * indexes again.
     */
    public List<SearchChange> listChanges(int pageSize) {
        if (pageSize < 0 || pageSize > MAX_PAGE_SIZE) {
            throw invalidArgument("The page size must be between 1 and 1000.");
        }
        List<QueuedChange> queued =
                jdbc.sql("SELECT seq, record FROM " + outbox + " ORDER BY seq LIMIT :limit")
                        .param("limit", pageSize == 0 ? DEFAULT_PAGE_SIZE : pageSize)
                        .query((row, number) ->
                                new QueuedChange(
                                        row.getLong("seq"), row.getObject("record", UUID.class)))
                        .list();
        if (queued.isEmpty()) {
            return List.of();
        }

        LinkedHashSet<UUID> ids = new LinkedHashSet<>();
        for (QueuedChange change : queued) {
            ids.add(change.record());
        }
        Map<String, SearchDocument> documents = new HashMap<>();
        for (SearchDocument document : source.load(new ArrayList<>(ids))) {
            documents.put(document.getId(), document);
        }

        List<SearchChange> changes = new ArrayList<>(queued.size());
        for (QueuedChange change : queued) {
            String id = change.record().toString();
            SearchChange.Builder builder =
                    SearchChange.newBuilder().setSequence(change.sequence()).setId(id);
            SearchDocument document = documents.get(id);
            if (document != null) {
                builder.setDocument(document);
            }
            changes.add(builder.build());
        }
        return changes;
    }

    /**
     * Takes the changes of these sequences off the queue. They are named one by one, not "up to"
     * the last one: a transaction that took an earlier sequence but committed later is still to be
     * indexed.
     */
    public void ackChanges(List<Long> sequences) {
        if (sequences.size() > MAX_PAGE_SIZE) {
            throw invalidArgument("Too many sequences.");
        }
        if (!sequences.isEmpty()) {
            jdbc.sql("DELETE FROM " + outbox + " WHERE seq IN (:sequences)")
                    .param("sequences", sequences)
                    .update();
        }
    }

    /**
     * Queues a change for every record, in one statement, so that a new index gets every record
     * that exists, and every change made since through the trigger. Returns the sequence of the
     * last change queued, 0 when there are none.
     */
    public long queueReindex() {
        return jdbc.sql(
                        "WITH queued AS (INSERT INTO "
                                + outbox
                                + " (record) SELECT id FROM "
                                + table
                                + " ORDER BY created_at RETURNING seq) SELECT coalesce(max(seq), 0) AS last FROM queued")
                .query(Long.class)
                .single();
    }

    /** A name in a schema, each quoted as an identifier. */
    static String qualified(String schema, String name) {
        return quote(schema) + "." + quote(name);
    }

    private static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    private static RuntimeException invalidArgument(String message) {
        return Status.INVALID_ARGUMENT.withDescription(message).asRuntimeException();
    }

    private record QueuedChange(long sequence, UUID record) {}
}
