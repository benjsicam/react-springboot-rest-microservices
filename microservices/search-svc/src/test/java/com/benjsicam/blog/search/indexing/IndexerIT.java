package com.benjsicam.blog.search.indexing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchDocument;
import com.benjsicam.blog.proto.search.SearchInput;
import com.benjsicam.blog.search.InMemoryFeed;
import com.benjsicam.blog.search.OpenSearchContainers;
import com.benjsicam.blog.search.opensearch.BulkAction;
import com.benjsicam.blog.search.opensearch.IndexedDocument;
import com.benjsicam.blog.search.opensearch.SearchCluster;
import com.benjsicam.blog.search.opensearch.SearchIndex;
import com.benjsicam.blog.search.query.SearchQuery;
import com.benjsicam.blog.search.query.SearchRequests;
import io.grpc.Status;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IndexerIT {

    private static final SearchCluster CLUSTER = OpenSearchContainers.cluster();

    private final InMemoryFeed users = new InMemoryFeed(RecordType.RECORD_TYPE_USER);
    private final InMemoryFeed posts = new InMemoryFeed(RecordType.RECORD_TYPE_POST);
    private final InMemoryFeed comments = new InMemoryFeed(RecordType.RECORD_TYPE_COMMENT);

    private String prefix;
    private SearchIndex index;
    private Indexer indexer;

    @BeforeEach
    void setUp() {
        prefix = "indexer-" + UUID.randomUUID();
        index = new SearchIndex(CLUSTER, prefix);
        indexer =
                new Indexer(
                        index,
                        List.of(users.feed(), posts.feed(), comments.feed()),
                        Duration.ofMillis(50),
                        ObservationRegistry.NOOP);
    }

    @AfterEach
    void tearDown() {
        indexer.stop();
        assertThat(indexer.isRunning()).isFalse();
    }

    @Test
    void fillsANewIndexWithEveryRecordAndServesItAtOnce() {
        String alice = UUID.randomUUID().toString();
        users.put(user(alice, "Alice Liddell"));
        posts.put(post(UUID.randomUUID().toString(), alice, "Down the rabbit hole", false));
        comments.put(comment(UUID.randomUUID().toString(), alice, "Curiouser and curiouser"));

        indexer.start();

        awaitIndexed();
        assertThat(CLUSTER.aliased(prefix)).containsExactly(index.name());
        assertThat(CLUSTER.aliased(prefix + "-write")).containsExactly(index.name());
        assertThat(CLUSTER.filled(index.name())).isTrue();
        assertThat(ids("rabbit")).hasSize(1);
        assertThat(ids("alice")).hasSize(1);
        assertThat(ids("curiouser")).hasSize(1);
        // Every record once, by the fill: the feeds' changes are in it already
        assertThat(users.reindexes()).isOne();
    }

    @Test
    void doesNotFillAFilledIndexAgain() {
        posts.put(
                post(
                        UUID.randomUUID().toString(),
                        UUID.randomUUID().toString(),
                        "Tea party",
                        false));
        indexer.start();
        awaitIndexed();
        indexer.stop();

        Indexer restarted =
                new Indexer(
                        index,
                        List.of(users.feed(), posts.feed(), comments.feed()),
                        Duration.ofMillis(50),
                        ObservationRegistry.NOOP);
        restarted.prepare();
        assertThat(restarted.isFilling()).isFalse();
        assertThat(posts.reindexes()).isOne();
    }

    @Test
    void indexesChangesAndDeletesInTheOrderTheyWereMade() {
        indexer.start();
        awaitIndexed();

        String id = UUID.randomUUID().toString();
        String author = UUID.randomUUID().toString();
        posts.put(post(id, author, "A mad hatter", false));
        posts.put(post(id, author, "A march hare", false));
        awaitIndexed();
        assertThat(ids("hatter")).isEmpty();
        assertThat(ids("hare")).containsExactly(id);

        posts.delete(id);
        awaitIndexed();
        assertThat(ids("hare")).isEmpty();
    }

    @Test
    void ignoresChangesOlderThanTheIndexedRecord() {
        indexer.start();
        awaitIndexed();
        String id = UUID.randomUUID().toString();
        posts.put(post(id, UUID.randomUUID().toString(), "The queen of hearts", false));
        awaitIndexed();

        // A change indexed twice, the later first: the older one changes nothing
        IndexedDocument older =
                IndexedDocument.from(
                        post(id, UUID.randomUUID().toString(), "The cheshire cat", false)
                                .setType(RecordType.RECORD_TYPE_POST)
                                .build());
        CLUSTER.bulk(index.writeAlias(), List.of(new BulkAction("post:" + id, 1, older)));
        CLUSTER.refresh(prefix);

        assertThat(ids("cheshire")).isEmpty();
        assertThat(ids("queen")).containsExactly(id);
    }

    @Test
    void keepsTheChangesOfRecordsThatFailToIndex() {
        indexer.start();
        awaitIndexed();

        String broken = UUID.randomUUID().toString();
        posts.put(
                post(broken, UUID.randomUUID().toString(), "Jabberwocky", false)
                        .setCreatedAt("not a date"));
        posts.put(
                post(
                        UUID.randomUUID().toString(),
                        UUID.randomUUID().toString(),
                        "Bandersnatch",
                        false));

        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> {
                    CLUSTER.refresh(prefix);
                    assertThat(ids("bandersnatch")).hasSize(1);
                    assertThat(posts.pending()).containsExactly(broken);
                });

        // Fixed, the record is indexed with the next batch
        posts.put(post(broken, UUID.randomUUID().toString(), "Jabberwocky", false));
        awaitIndexed();
        assertThat(ids("jabberwocky")).containsExactly(broken);
    }

    @Test
    void retriesPreparingUntilEveryFeedAnswers() {
        comments.failWith(Status.UNAVAILABLE.asRuntimeException());
        posts.put(
                post(
                        UUID.randomUUID().toString(),
                        UUID.randomUUID().toString(),
                        "Looking glass",
                        false));

        indexer.start();
        await().atMost(Duration.ofSeconds(10)).until(() -> CLUSTER.exists(index.name()));
        assertThat(CLUSTER.filled(index.name())).isFalse();

        comments.failWith(null);
        awaitIndexed();
        assertThat(ids("glass")).hasSize(1);
    }

    @Test
    void createsAndFillsTheIndexAgainWhenItIsDeleted() {
        posts.put(
                post(
                        UUID.randomUUID().toString(),
                        UUID.randomUUID().toString(),
                        "The walrus",
                        false));
        indexer.start();
        awaitIndexed();

        CLUSTER.delete(index.name());
        posts.put(
                post(
                        UUID.randomUUID().toString(),
                        UUID.randomUUID().toString(),
                        "The carpenter",
                        false));

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> {
                    assertThat(posts.reindexes()).isEqualTo(2);
                    assertThat(CLUSTER.exists(index.name())).isTrue();
                });
        awaitIndexed();
        assertThat(ids("walrus")).hasSize(1);
        assertThat(ids("carpenter")).hasSize(1);
    }

    @Test
    void servesThePreviousVersionUntilTheNewOneIsFilled() {
        // A previous version of the index, which searches use
        String previous = prefix + "-v0";
        CLUSTER.create(previous, OpenSearchContainers.definition());
        CLUSTER.moveAlias(prefix, List.of(), previous);
        CLUSTER.moveAlias(prefix + "-write", List.of(), previous);
        String id = UUID.randomUUID().toString();
        CLUSTER.bulk(
                prefix + "-write",
                List.of(
                        new BulkAction(
                                "post:" + id,
                                1,
                                IndexedDocument.from(
                                        post(id, UUID.randomUUID().toString(), "Old version", false)
                                                .setType(RecordType.RECORD_TYPE_POST)
                                                .build()))));
        CLUSTER.refresh(prefix);
        posts.put(
                post(
                        UUID.randomUUID().toString(),
                        UUID.randomUUID().toString(),
                        "New version",
                        false));

        // Filling: indexing goes to the new version, searches to the previous one
        indexer.prepare();
        assertThat(indexer.isFilling()).isTrue();
        assertThat(CLUSTER.aliased(prefix)).containsExactly(previous);
        assertThat(CLUSTER.aliased(prefix + "-write")).containsExactly(index.name());
        assertThat(ids("version")).hasSize(1);

        indexer.start();
        awaitIndexed();
        assertThat(CLUSTER.aliased(prefix)).containsExactly(index.name());
        assertThat(CLUSTER.exists(previous)).isFalse();
        assertThat(ids("version")).hasSize(1);
    }

    private void awaitIndexed() {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> {
                    assertThat(users.isDrained() && posts.isDrained() && comments.isDrained())
                            .isTrue();
                    assertThat(indexer.isFilling()).isFalse();
                    assertThat(CLUSTER.aliased(prefix)).containsExactly(index.name());
                });
        CLUSTER.refresh(prefix);
    }

    private List<String> ids(String text) {
        SearchQuery query = SearchQuery.parse(SearchInput.newBuilder().setQuery(text).build());
        return CLUSTER.search(SearchRequests.of(query, prefix)).hits().hits().stream()
                .map(hit -> hit.source().id())
                .toList();
    }

    static SearchDocument.Builder user(String id, String name) {
        return SearchDocument.newBuilder()
                .setId(id)
                .setName(name)
                .setCreatedAt("2026-12-01T00:00:00.000Z");
    }

    static SearchDocument.Builder post(String id, String author, String title, boolean draft) {
        return SearchDocument.newBuilder()
                .setId(id)
                .setAuthor(author)
                .setOwner(author)
                .setTitle(title)
                .setBody("The body of " + title)
                .setDraft(draft)
                .setCreatedAt("2026-12-02T00:00:00.000Z");
    }

    static SearchDocument.Builder comment(String id, String author, String text) {
        return SearchDocument.newBuilder()
                .setId(id)
                .setAuthor(author)
                .setPost(UUID.randomUUID().toString())
                .setOwner(author)
                .setText(text)
                .setCreatedAt("2026-12-03T00:00:00.000Z");
    }
}
