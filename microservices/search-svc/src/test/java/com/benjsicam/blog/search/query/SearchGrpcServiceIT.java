package com.benjsicam.blog.search.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.benjsicam.blog.proto.search.Highlight;
import com.benjsicam.blog.proto.search.HighlightPart;
import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchDocument;
import com.benjsicam.blog.proto.search.SearchHit;
import com.benjsicam.blog.proto.search.SearchInput;
import com.benjsicam.blog.proto.search.SearchPayload;
import com.benjsicam.blog.proto.search.SearchServiceGrpc;
import com.benjsicam.blog.proto.search.SearchSort;
import com.benjsicam.blog.search.InMemoryFeed;
import com.benjsicam.blog.search.OpenSearchContainers;
import com.benjsicam.blog.search.indexing.Feed;
import com.benjsicam.blog.search.opensearch.SearchIndex;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.health.v1.HealthGrpc;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.grpc.client.GrpcChannelFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;

@SpringBootTest(
        properties = {
            "USERS_SVC_URL=static://localhost:1",
            "POSTS_SVC_URL=static://localhost:1",
            "COMMENTS_SVC_URL=static://localhost:1",
            "blog.search.index=grpc-test",
            "blog.search.poll-interval=50ms"
        })
@AutoConfigureTestGrpcTransport
class SearchGrpcServiceIT {

    private static final InMemoryFeed USERS = new InMemoryFeed(RecordType.RECORD_TYPE_USER);
    private static final InMemoryFeed POSTS = new InMemoryFeed(RecordType.RECORD_TYPE_POST);
    private static final InMemoryFeed COMMENTS = new InMemoryFeed(RecordType.RECORD_TYPE_COMMENT);

    private static final String ALICE = UUID.randomUUID().toString();
    private static final String BOB = UUID.randomUUID().toString();
    private static final String HELLO = UUID.randomUUID().toString();
    private static final String POSTING = UUID.randomUUID().toString();
    private static final String DRAFT = UUID.randomUUID().toString();
    private static final String BUILDING = UUID.randomUUID().toString();
    private static final String GREETING = UUID.randomUUID().toString();
    private static final String DRAFT_COMMENT = UUID.randomUUID().toString();

    static {
        USERS.put(
                SearchDocument.newBuilder()
                        .setId(ALICE)
                        .setName("Alice Liddell")
                        .setCreatedAt("2026-11-01T00:00:00.000Z"));
        USERS.put(
                SearchDocument.newBuilder()
                        .setId(BOB)
                        .setName("Bob Builder")
                        .setCreatedAt("2026-11-02T00:00:00.000Z"));
        POSTS.put(
                post(
                        HELLO,
                        ALICE,
                        "Hello world",
                        "The quick brown fox jumps over the lazy dog",
                        false,
                        "2026-12-01"));
        POSTS.put(
                post(
                        POSTING,
                        ALICE,
                        "Writing posts about search",
                        "Posting every day",
                        false,
                        "2026-12-02"));
        POSTS.put(post(DRAFT, ALICE, "Secret plans", "Not yet published", true, "2026-12-03"));
        POSTS.put(
                post(
                        BUILDING,
                        BOB,
                        "Building sheds",
                        "Hello from the workshop",
                        false,
                        "2026-12-04"));
        COMMENTS.put(comment(GREETING, BOB, HELLO, ALICE, "Hello to you too", false, "2026-12-05"));
        COMMENTS.put(
                comment(
                        DRAFT_COMMENT,
                        BOB,
                        DRAFT,
                        ALICE,
                        "Looking forward to the secret",
                        true,
                        "2026-12-06"));
    }

    @TestBean private Feed usersFeed;

    @TestBean private Feed postsFeed;

    @TestBean private Feed commentsFeed;

    static Feed usersFeed() {
        return USERS.feed();
    }

    static Feed postsFeed() {
        return POSTS.feed();
    }

    static Feed commentsFeed() {
        return COMMENTS.feed();
    }

    @DynamicPropertySource
    static void openSearch(DynamicPropertyRegistry registry) {
        registry.add("blog.search.opensearch.url", OpenSearchContainers::url);
    }

    @Autowired private GrpcChannelFactory channels;

    @Autowired private SearchIndex index;

    private SearchServiceGrpc.SearchServiceBlockingStub search;

    @BeforeEach
    void setUp() {
        search = SearchServiceGrpc.newBlockingStub(channels.createChannel("search"));
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> {
                    assertThat(USERS.isDrained() && POSTS.isDrained() && COMMENTS.isDrained())
                            .isTrue();
                    assertThat(index.cluster().filled(index.name())).isTrue();
                });
        index.cluster().refresh(index.alias());
    }

    @Test
    void findsRecordsOfEveryTypeWithTheirMatchesHighlighted() {
        SearchPayload payload = search.search(query("hello").build());

        assertThat(ids(payload)).containsExactlyInAnyOrder(HELLO, BUILDING, GREETING);
        assertThat(payload.getTotalCount()).isEqualTo(3);
        assertThat(payload.getHasNextPage()).isFalse();
        SearchHit hello = hit(payload, HELLO);
        assertThat(hello.getType()).isEqualTo(RecordType.RECORD_TYPE_POST);
        assertThat(hello.getScore()).isPositive();
        assertThat(hello.getHighlightsList())
                .extracting(Highlight::getField)
                .containsExactly("title", "body");
        assertThat(hello.getHighlights(0).getPartsList())
                .containsExactly(part("Hello", true), part(" world", false));
        // A body without a match is given from its start
        assertThat(hello.getHighlights(1).getPartsList())
                .containsExactly(part("The quick brown fox jumps over the lazy dog", false));
        assertThat(hit(payload, GREETING).getType()).isEqualTo(RecordType.RECORD_TYPE_COMMENT);
    }

    @Test
    void highlightsMatchesAtEitherEndOfAField() {
        SearchHit hello = search.search(query("world").build()).getHits(0);

        assertThat(hello.getHighlights(0).getPartsList())
                .containsExactly(part("Hello ", false), part("world", true));
    }

    @Test
    void findsUsersByNameOnly() {
        SearchPayload payload =
                search.search(query("alice").addTypes(RecordType.RECORD_TYPE_USER).build());

        assertThat(ids(payload)).containsExactly(ALICE);
        assertThat(payload.getHits(0).getType()).isEqualTo(RecordType.RECORD_TYPE_USER);
        assertThat(payload.getHits(0).getHighlights(0).getField()).isEqualTo("name");
    }

    @Test
    void forgivesTyposAndStemsWords() {
        assertThat(ids(search.search(query("helo wrld").build()))).contains(HELLO);
        assertThat(ids(search.search(query("post").build()))).containsExactly(POSTING);
    }

    @Test
    void matchesTheStartOfTheLastWordAsTheUserTypesIt() {
        assertThat(ids(search.search(query("quick bro").build()))).containsExactly(HELLO);
    }

    @Test
    void takesQueriesWithOperatorsAsWritten() {
        assertThat(ids(search.search(query("\"quick brown\"").build()))).containsExactly(HELLO);
        assertThat(ids(search.search(query("\"brown quick\"").build()))).isEmpty();
        assertThat(ids(search.search(query("hello -world").build())))
                .containsExactlyInAnyOrder(BUILDING, GREETING);
        // Without typos forgiven
        assertThat(ids(search.search(query("\"helo\"").build()))).isEmpty();
    }

    @Test
    void showsDraftsAndTheCommentsOnThemOnlyToTheirOwner() {
        assertThat(ids(search.search(query("secret").build()))).isEmpty();
        assertThat(ids(search.search(query("secret").setViewer(BOB).build()))).isEmpty();
        assertThat(ids(search.search(query("secret").setViewer(ALICE).build())))
                .containsExactlyInAnyOrder(DRAFT, DRAFT_COMMENT);
    }

    @Test
    void filtersByTypeAuthorAndTime() {
        assertThat(
                        ids(
                                search.search(
                                        query("hello")
                                                .addTypes(RecordType.RECORD_TYPE_COMMENT)
                                                .build())))
                .containsExactly(GREETING);
        assertThat(ids(search.search(query("hello").setAuthor(BOB).build())))
                .containsExactlyInAnyOrder(BUILDING, GREETING);
        assertThat(ids(search.search(query("hello").setFrom("2026-12-04T00:00:00Z").build())))
                .containsExactlyInAnyOrder(BUILDING, GREETING);
        assertThat(ids(search.search(query("hello").setTo("2026-12-04T00:00:00+00:00").build())))
                .containsExactly(HELLO);
    }

    @Test
    void pagesTheNewestFirst() {
        List<String> ids = new ArrayList<>();
        SearchInput.Builder input =
                query("hello").setSort(SearchSort.SEARCH_SORT_NEWEST).setFirst(1);
        SearchPayload page;
        do {
            page = search.search(input.build());
            assertThat(page.getHitsCount()).isOne();
            assertThat(page.getTotalCount()).isEqualTo(3);
            ids.add(page.getHits(0).getId());
            input.setAfter(page.getHits(0).getCursor());
        } while (page.getHasNextPage());

        assertThat(ids).containsExactly(GREETING, BUILDING, HELLO);
    }

    @Test
    void pagesTheBestMatchesFirst() {
        SearchPayload first = search.search(query("hello").setFirst(2).build());
        SearchPayload second =
                search.search(
                        query("hello").setFirst(2).setAfter(first.getHits(1).getCursor()).build());

        assertThat(first.getHasNextPage()).isTrue();
        assertThat(second.getHasNextPage()).isFalse();
        List<String> ids = new ArrayList<>(ids(first));
        ids.addAll(ids(second));
        assertThat(ids).containsExactlyInAnyOrder(HELLO, BUILDING, GREETING);
        assertThat(first.getHits(0).getScore()).isGreaterThanOrEqualTo(first.getHits(1).getScore());
    }

    @Test
    void rejectsSearchesThatAreNotValid() {
        String relevanceCursor =
                search.search(query("hello").setFirst(1).build()).getHits(0).getCursor();

        assertInvalid(query("   "), "The query must be 1 to 200 characters.");
        assertInvalid(query("a".repeat(201)), "The query must be 1 to 200 characters.");
        assertInvalid(
                query("hello").addTypes(RecordType.RECORD_TYPE_UNSPECIFIED),
                "Unknown record type.");
        assertInvalid(query("hello").setAuthor("bob"), "The author must be a user id.");
        assertInvalid(query("hello").setFrom("yesterday"), "from and to must be ISO 8601 dates.");
        assertInvalid(
                query("hello").setFrom("2026-02-30T00:00:00Z"),
                "from and to must be ISO 8601 dates.");
        assertInvalid(
                query("hello").setFrom("2026-12-02T00:00:00Z").setTo("2026-12-01T00:00:00Z"),
                "from must be before to.");
        assertInvalid(query("hello").setFirst(51), "The page size must be between 1 and 50.");
        assertInvalid(query("hello").setAfter("not a cursor"), "Invalid cursor.");
        assertInvalid(
                query("hello").setSort(SearchSort.SEARCH_SORT_NEWEST).setAfter(relevanceCursor),
                "Invalid cursor.");
    }

    @Test
    void isReadyWhileOpenSearchAnswers() {
        HealthGrpc.HealthBlockingStub health =
                HealthGrpc.newBlockingStub(channels.createChannel("health"));

        for (String service : List.of("", "liveness", "search.SearchService")) {
            assertThat(
                            health.check(
                                            HealthCheckRequest.newBuilder()
                                                    .setService(service)
                                                    .build())
                                    .getStatus())
                    .isEqualTo(ServingStatus.SERVING);
        }
        assertThat(
                        health.check(
                                        HealthCheckRequest.newBuilder()
                                                .setService("search.SearchFeedService")
                                                .build())
                                .getStatus())
                .isEqualTo(ServingStatus.SERVICE_UNKNOWN);
    }

    private void assertInvalid(SearchInput.Builder input, String message) {
        assertThatThrownBy(() -> search.search(input.build()))
                .isInstanceOfSatisfying(
                        StatusRuntimeException.class,
                        error -> {
                            assertThat(error.getStatus().getCode())
                                    .isEqualTo(Status.Code.INVALID_ARGUMENT);
                            assertThat(error.getStatus().getDescription()).isEqualTo(message);
                        });
    }

    private static SearchInput.Builder query(String text) {
        return SearchInput.newBuilder().setQuery(text);
    }

    private static List<String> ids(SearchPayload payload) {
        return payload.getHitsList().stream().map(SearchHit::getId).toList();
    }

    private static SearchHit hit(SearchPayload payload, String id) {
        return payload.getHitsList().stream()
                .filter(hit -> hit.getId().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private static HighlightPart part(String text, boolean match) {
        return HighlightPart.newBuilder().setText(text).setMatch(match).build();
    }

    private static SearchDocument.Builder post(
            String id, String author, String title, String body, boolean draft, String day) {
        return SearchDocument.newBuilder()
                .setId(id)
                .setAuthor(author)
                .setOwner(author)
                .setTitle(title)
                .setBody(body)
                .setDraft(draft)
                .setCreatedAt(day + "T00:00:00.000Z");
    }

    private static SearchDocument.Builder comment(
            String id,
            String author,
            String post,
            String postAuthor,
            String text,
            boolean draft,
            String day) {
        return SearchDocument.newBuilder()
                .setId(id)
                .setAuthor(author)
                .setPost(post)
                .setOwner(postAuthor)
                .setText(text)
                .setDraft(draft)
                .setCreatedAt(day + "T00:00:00.000Z");
    }
}
