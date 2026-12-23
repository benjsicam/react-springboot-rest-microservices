package com.benjsicam.blog.search.indexing;

import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchChange;
import com.benjsicam.blog.search.opensearch.BulkAction;
import com.benjsicam.blog.search.opensearch.BulkResult;
import com.benjsicam.blog.search.opensearch.IndexedDocument;
import com.benjsicam.blog.search.opensearch.SearchIndex;
import com.benjsicam.blog.search.opensearch.SearchUnavailableException;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Keeps the index up to date with the services' records: it reads each service's feed in order,
 * indexes the records that changed, and acknowledges the changes it indexed, so that the feed keeps
 * any it did not.
 *
 * <p>A feed is read every poll interval while it is idle, at once again while it has a backlog, and
 * after a growing pause, up to {@link #MAX_BACKOFF}, while it or OpenSearch fails. Indexing runs in
 * the background, from when the application has started: searches are answered while the index
 * fills.
 */
public class Indexer implements SmartLifecycle {

    public static final int BATCH_SIZE = 500;

    public static final Duration MAX_BACKOFF = Duration.ofSeconds(30);

    /** How long stopping waits for the batches being indexed. */
    private static final Duration STOP_TIMEOUT = Duration.ofSeconds(30);

    private static final Logger log = LoggerFactory.getLogger(Indexer.class);

    private final SearchIndex index;
    private final List<Feed> feeds;
    private final Duration interval;
    private final ObservationRegistry observations;

    /** Lets one feed at a time prepare the index again, and guards {@link #filling}. */
    private final ReentrantLock lock = new ReentrantLock();

    /**
     * While a new version of the index fills, the last change that the fill queued in each feed
     * that has not passed it yet.
     */
    private Map<RecordType, Long> filling = new EnumMap<>(RecordType.class);

    private CountDownLatch stopping = new CountDownLatch(0);
    private Thread runner;

    public Indexer(
            SearchIndex index,
            List<Feed> feeds,
            Duration interval,
            ObservationRegistry observations) {
        this.index = index;
        this.feeds = List.copyOf(feeds);
        this.interval = interval;
        this.observations = observations;
    }

    @Override
    public synchronized void start() {
        if (isRunning()) {
            return;
        }
        stopping = new CountDownLatch(1);
        runner = Thread.ofVirtual().name("indexer").start(this::run);
    }

    /** Stops indexing, once the batches being indexed are done. */
    @Override
    public synchronized void stop() {
        stopping.countDown();
        if (runner == null) {
            return;
        }
        try {
            if (!runner.join(STOP_TIMEOUT)) {
                log.warn("The indexer did not stop within {} s", STOP_TIMEOUT.toSeconds());
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return runner != null && runner.isAlive();
    }

    /**
     * Indexes until stopped. It prepares the index first, retrying until OpenSearch and the feeds
     * answer.
     */
    void run() {
        Duration backoff = interval;
        while (true) {
            try {
                prepare();
                break;
            } catch (RuntimeException error) {
                log.atWarn()
                        .addKeyValue("retryInMs", backoff.toMillis())
                        .setCause(error)
                        .log("Failed to prepare the search index; retrying");
                if (!pause(backoff)) {
                    return;
                }
                backoff = longer(backoff);
            }
        }

        try (ExecutorService followers =
                Executors.newThreadPerTaskExecutor(
                        Thread.ofVirtual().name("indexer-", 0).factory())) {
            for (Feed feed : feeds) {
                followers.execute(() -> follow(feed));
            }
        }
    }

    /**
     * Prepares the index (see {@link SearchIndex#prepare}) and, when its version is to be filled,
     * queues every record of every feed again. A fill that a restart interrupted starts over:
     * indexing a record twice changes nothing.
     */
    void prepare() {
        lock.lock();
        try {
            Observation.createNotStarted("search.indexer.prepare", observations)
                    .contextualName("prepare " + index.name())
                    .observe(() -> {
                        if (!index.prepare()) {
                            return;
                        }
                        Map<RecordType, Long> queued = new EnumMap<>(RecordType.class);
                        for (Feed feed : feeds) {
                            queued.put(feed.type(), feed.client().queueReindex());
                        }
                        filling = queued;
                        log.atInfo()
                                .addKeyValue("index", index.name())
                                .log("Filling the search index with every record");
                    });
        } finally {
            lock.unlock();
        }
    }

    /** Indexes a feed's changes until stopped. */
    private void follow(Feed feed) {
        Duration backoff = interval;
        while (!isStopping()) {
            int count;
            try {
                count = step(feed);
            } catch (RuntimeException error) {
                if (isStopping()) {
                    return;
                }
                log.atWarn()
                        .addKeyValue("feed", IndexedDocument.typeName(feed.type()))
                        .addKeyValue("retryInMs", backoff.toMillis())
                        .setCause(error)
                        .log("Failed to index changes; retrying");

                // The index is gone (deleted by hand, a cluster restored
                // empty): it is created and filled again
                if (SearchUnavailableException.isStatus(error, 404)) {
                    prepareAgain();
                }
                pause(backoff);
                backoff = longer(backoff);
                continue;
            }

            // A backlog: the next batch at once
            if (count < BATCH_SIZE) {
                pause(interval);
            }
            backoff = interval;
        }
    }

    private void prepareAgain() {
        try {
            prepare();
        } catch (RuntimeException error) {
            log.atWarn().setCause(error).log("Failed to prepare the search index");
        }
    }

    /** Indexes a batch of a feed's changes, and returns how many it read. */
    int step(Feed feed) {
        List<SearchChange> changes = feed.client().listChanges(BATCH_SIZE);
        if (changes.isEmpty()) {
            passed(feed.type(), 0);
            return 0;
        }

        String name = IndexedDocument.typeName(feed.type());
        Observation observation =
                Observation.createNotStarted("search.indexer.batches", observations)
                        .contextualName("index " + name)
                        .lowCardinalityKeyValue("app.search.type", name)
                        .highCardinalityKeyValue(
                                "app.search.changes", String.valueOf(changes.size()));
        observation.observe(() -> index(feed, changes, observation));
        return changes.size();
    }

    private void index(Feed feed, List<SearchChange> changes, Observation observation) {
        // One action per record, at its latest change: the record is the same in each of its
        // changes, as it is now
        Map<String, SearchChange> latest = new LinkedHashMap<>();
        for (SearchChange change : changes) {
            SearchChange previous = latest.get(change.getId());
            if (previous == null || change.getSequence() > previous.getSequence()) {
                latest.put(change.getId(), change);
            }
        }

        List<BulkAction> actions = new ArrayList<>();
        for (SearchChange change : latest.values()) {
            IndexedDocument document =
                    change.hasDocument() ? IndexedDocument.from(change.getDocument()) : null;
            actions.add(
                    new BulkAction(
                            IndexedDocument.documentId(feed.type(), change.getId()),
                            change.getSequence(),
                            document));
        }

        BulkResult result = index.cluster().bulk(index.writeAlias(), actions);
        if (!result.failed().isEmpty()) {
            // They stay in the feed, and are retried with the next batches
            observation.error(new IllegalStateException("some records were not indexed"));
            log.atError()
                    .addKeyValue("feed", IndexedDocument.typeName(feed.type()))
                    .addKeyValue("count", result.failed().size())
                    .addKeyValue("errors", result.failures())
                    .addKeyValue("ids", result.failed())
                    .log("Some records were not indexed");
        }

        Set<String> failed = new HashSet<>(result.failed());
        List<Long> acked = new ArrayList<>();
        for (SearchChange change : changes) {
            if (!failed.contains(IndexedDocument.documentId(feed.type(), change.getId()))) {
                acked.add(change.getSequence());
            }
        }

        // Should the acknowledgment fail, the changes are indexed again
        // with the next batch, which changes nothing
        feed.client().ackChanges(acked);

        if (acked.size() == changes.size()) {
            passed(feed.type(), changes.getFirst().getSequence());
        }
    }

    /**
     * Records that a feed's oldest pending change is now {@code lowest} (0 for none), and promotes
     * the index once every feed is past the changes its fill queued.
     */
    private void passed(RecordType type, long lowest) {
        lock.lock();
        try {
            Long last = filling.get(type);
            if (last == null || (lowest != 0 && lowest <= last)) {
                return;
            }

            filling.remove(type);
            if (!filling.isEmpty()) {
                return;
            }

            try {
                index.promote();
            } catch (RuntimeException error) {
                // Tried again when a feed is next read
                filling.put(type, last);
                log.atWarn().setCause(error).log("Failed to swap to the new search index");
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether the index is filling: whether some feed has yet to pass the changes that its fill
     * queued.
     */
    boolean isFilling() {
        lock.lock();
        try {
            return !filling.isEmpty();
        } finally {
            lock.unlock();
        }
    }

    private boolean isStopping() {
        return stopping.getCount() == 0;
    }

    /** Waits for a while, or until stopped: false then. */
    private boolean pause(Duration duration) {
        try {
            return !stopping.await(duration.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static Duration longer(Duration backoff) {
        Duration doubled = backoff.multipliedBy(2);
        return doubled.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : doubled;
    }
}
