package com.benjsicam.blog.gateway.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.gateway.auth.RateLimit;
import com.benjsicam.blog.gateway.testing.Api;
import com.benjsicam.blog.gateway.testing.E2eTestBase;
import com.benjsicam.blog.gateway.testing.FakeTable;
import com.benjsicam.blog.proto.search.Highlight;
import com.benjsicam.blog.proto.search.HighlightPart;
import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchHit;
import com.benjsicam.blog.proto.search.SearchInput;
import com.benjsicam.blog.proto.search.SearchPayload;
import com.benjsicam.blog.proto.search.SearchSort;
import io.grpc.Status;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * Searching: the records found, as the viewer may see them, and the failures of the search service.
 */
class SearchE2eIT extends E2eTestBase {

    private static final String AUTHOR = "00000000-0000-4000-8000-a00000000001";
    private static final String READER = "00000000-0000-4000-8000-a00000000002";
    private static final String PUBLISHED = "00000000-0000-4000-8000-b00000000001";
    private static final String DRAFT = "00000000-0000-4000-8000-b00000000002";
    private static final String ON_PUBLISHED = "00000000-0000-4000-8000-c00000000001";
    private static final String ON_DRAFT = "00000000-0000-4000-8000-c00000000002";

    private static SearchHit hit(RecordType type, String id) {
        return SearchHit.newBuilder()
                .setType(type)
                .setId(id)
                .setScore(1.5f)
                .setCursor(id)
                .addHighlights(
                        Highlight.newBuilder()
                                .setField("title")
                                .addParts(
                                        HighlightPart.newBuilder().setText("zebra").setMatch(true)))
                .build();
    }

    /** Has the search service find these records, and nothing more. */
    private void answer(SearchHit... hits) {
        search.payload =
                SearchPayload.newBuilder()
                        .addAllHits(List.of(hits))
                        .setTotalCount(hits.length)
                        .build();
    }

    private Api.Response search(String q) {
        return api.request("GET", "/search").query("q", q).send();
    }

    /** The id of each record found. */
    private static List<String> idsOf(JsonNode page) {
        return page.path("data")
                .valueStream()
                .map(result -> result.path(result.path("type").asString()).path("id").asString())
                .toList();
    }

    @BeforeEach
    void seedRecords() {
        seed(
                users.table,
                Map.of("id", AUTHOR, "name", "Zebra Author", "email", "author@example.com"));
        seed(users.table, Map.of("id", READER, "name", "Reader", "email", "reader@example.com"));
        seed(
                posts.table,
                Map.of(
                        "id",
                        PUBLISHED,
                        "title",
                        "Zebra crossing",
                        "body",
                        "Body",
                        "published",
                        true,
                        "author",
                        AUTHOR));
        seed(
                posts.table,
                Map.of(
                        "id",
                        DRAFT,
                        "title",
                        "Zebra draft",
                        "body",
                        "Body",
                        "published",
                        false,
                        "author",
                        AUTHOR));
        seed(
                comments.table,
                Map.of(
                        "id",
                        ON_PUBLISHED,
                        "text",
                        "Zebra comment",
                        "post",
                        PUBLISHED,
                        "author",
                        READER,
                        "postDraft",
                        false,
                        "postAuthor",
                        AUTHOR));
        seed(
                comments.table,
                Map.of(
                        "id",
                        ON_DRAFT,
                        "text",
                        "Zebra note",
                        "post",
                        DRAFT,
                        "author",
                        AUTHOR,
                        "postDraft",
                        true,
                        "postAuthor",
                        AUTHOR));
    }

    @Test
    void answersTheRecordsFoundInTheOrderOfTheSearchWithTheirAuthorsAndWithoutEmails() {
        search.payload =
                SearchPayload.newBuilder()
                        .addHits(hit(RecordType.RECORD_TYPE_COMMENT, ON_PUBLISHED))
                        .addHits(hit(RecordType.RECORD_TYPE_POST, PUBLISHED))
                        .addHits(hit(RecordType.RECORD_TYPE_USER, AUTHOR))
                        .setTotalCount(7)
                        .setHasNextPage(true)
                        .build();

        Api.Response response =
                api.request("GET", "/search")
                        .query("q", "zebra")
                        .query("type", "post,comment,user")
                        .query("author", AUTHOR)
                        .query("sort", "newest")
                        .query("first", "3")
                        .query("after", "previous")
                        .query("from", "2026-01-01T00:00:00Z")
                        .send();
        JsonNode body = response.json();

        assertThat(response.status()).isEqualTo(200);
        assertThat(search.inputs)
                .containsExactly(
                        SearchInput.newBuilder()
                                .setQuery("zebra")
                                .addTypes(RecordType.RECORD_TYPE_POST)
                                .addTypes(RecordType.RECORD_TYPE_COMMENT)
                                .addTypes(RecordType.RECORD_TYPE_USER)
                                .setAuthor(AUTHOR)
                                .setFrom("2026-01-01T00:00:00Z")
                                .setSort(SearchSort.SEARCH_SORT_NEWEST)
                                .setFirst(3)
                                .setAfter("previous")
                                .build());
        assertThat(body.path("data").valueStream().map(result -> result.path("type").asString()))
                .containsExactly("comment", "post", "user");

        JsonNode comment = body.path("data").get(0);
        assertThat(comment.propertyNames())
                .containsExactly("type", "score", "cursor", "highlights", "comment");
        assertThat(comment.path("score").asDouble()).isEqualTo(1.5);
        assertThat(comment.path("cursor").asString()).isEqualTo(ON_PUBLISHED);
        assertThat(comment.path("highlights"))
                .isEqualTo(
                        json(
                                "[{\"field\":\"title\",\"parts\":[{\"text\":\"zebra\",\"match\":true}]}]"));
        assertThat(comment.at("/comment/id").asString()).isEqualTo(ON_PUBLISHED);
        assertThat(comment.at("/comment/text").asString()).isEqualTo("Zebra comment");
        assertThat(comment.at("/comment/author/name").asString()).isEqualTo("Reader");
        assertThat(comment.at("/comment/post/id").asString()).isEqualTo(PUBLISHED);

        assertThat(body.at("/data/1/post/id").asString()).isEqualTo(PUBLISHED);
        assertThat(body.at("/data/1/post/author/id").asString()).isEqualTo(AUTHOR);
        assertThat(body.at("/data/1/post/author/name").asString()).isEqualTo("Zebra Author");
        assertThat(body.at("/data/2/user/id").asString()).isEqualTo(AUTHOR);
        assertThat(body.at("/data/2/user/name").asString()).isEqualTo("Zebra Author");
        assertThat(response.text()).doesNotContain("@example.com");
        assertThat(body.path("pageInfo"))
                .isEqualTo(
                        json(
                                "{\"startCursor\":\""
                                        + ON_PUBLISHED
                                        + "\",\"endCursor\":\""
                                        + AUTHOR
                                        + "\",\"hasNextPage\":true,\"hasPreviousPage\":true}"));
        assertThat(body.path("totalCount").asLong()).isEqualTo(7);
    }

    @Test
    void looksUpTheRecordsOfAPageWithOneCallPerServiceAndRelation() {
        answer(
                hit(RecordType.RECORD_TYPE_POST, PUBLISHED),
                hit(RecordType.RECORD_TYPE_COMMENT, ON_PUBLISHED),
                hit(RecordType.RECORD_TYPE_USER, READER));

        assertThat(search("zebra").status()).isEqualTo(200);

        // The posts found, then the posts of the comments found
        assertThat(posts.table.calls().stream().map(FakeTable.Call::method))
                .containsExactly("findMany", "findMany");
        assertThat(comments.table.calls().stream().map(FakeTable.Call::method))
                .containsExactly("findMany");
        assertThat(users.table.calls().stream().map(FakeTable.Call::method))
                .containsExactly("findMany");
    }

    @Test
    void leavesOutADraftAndTheCommentsOnItForAnyoneButItsAuthor() {
        SearchHit[] found = {
            hit(RecordType.RECORD_TYPE_POST, DRAFT),
            hit(RecordType.RECORD_TYPE_COMMENT, ON_DRAFT),
            hit(RecordType.RECORD_TYPE_POST, PUBLISHED)
        };
        answer(found);

        JsonNode visitor = search("zebra").json();

        assertThat(idsOf(visitor)).containsExactly(PUBLISHED);
        // What is left out is not counted either
        assertThat(visitor.path("totalCount").asLong()).isEqualTo(1);

        String someone = signupAndLogin("someone@example.com").path("id").asString();

        assertThat(idsOf(search("zebra").json())).containsExactly(PUBLISHED);
        assertThat(search.inputs.getLast().getViewer()).isEqualTo(someone);
    }

    @Test
    void answersTheAuthorTheirDraftAndTheCommentsOnIt() {
        String author = signupAndLogin("author@example.org").path("id").asString();
        posts.table.row(DRAFT).put("author", author);
        comments.table.row(ON_DRAFT).put("postAuthor", author);
        answer(
                hit(RecordType.RECORD_TYPE_POST, DRAFT),
                hit(RecordType.RECORD_TYPE_COMMENT, ON_DRAFT));

        JsonNode body = search("zebra").json();

        assertThat(body.path("data").valueStream().map(result -> result.path("type").asString()))
                .containsExactly("post", "comment");
        assertThat(body.at("/data/1/comment/post/id").asString()).isEqualTo(DRAFT);
        assertThat(body.at("/data/1/comment/post/published").asBoolean(true)).isFalse();
    }

    @Test
    void leavesOutTheRecordsDeletedSinceTheyWereIndexed() {
        answer(
                hit(RecordType.RECORD_TYPE_POST, UUID.randomUUID().toString()),
                hit(RecordType.RECORD_TYPE_COMMENT, UUID.randomUUID().toString()),
                hit(RecordType.RECORD_TYPE_USER, UUID.randomUUID().toString()),
                hit(RecordType.RECORD_TYPE_POST, PUBLISHED));

        Api.Response response = search("zebra");

        assertThat(response.status()).isEqualTo(200);
        assertThat(idsOf(response.json())).containsExactly(PUBLISHED);
        assertThat(response.json().path("totalCount").asLong()).isEqualTo(1);
    }

    static Stream<Arguments> invalidSearches() {
        return Stream.of(
                Arguments.of("an empty query", Map.of("q", "")),
                Arguments.of("no query", Map.of()),
                Arguments.of("a query over 200 characters", Map.of("q", "z".repeat(201))),
                Arguments.of("an unknown type", Map.of("q", "zebra", "type", "video")),
                Arguments.of(
                        "an author that is not an id", Map.of("q", "zebra", "author", "someone")),
                Arguments.of(
                        "a date that is not ISO 8601", Map.of("q", "zebra", "from", "yesterday")),
                Arguments.of("a page over 50", Map.of("q", "zebra", "first", "51")),
                Arguments.of("an unknown sort", Map.of("q", "zebra", "sort", "oldest")));
    }

    @ParameterizedTest(name = "refuses {0}")
    @MethodSource("invalidSearches")
    void refusesAnInvalidSearch(String description, Map<String, String> query) {
        Api.Request request = api.request("GET", "/search");
        query.forEach(request::query);

        expectError(request.send(), 400, "BAD_REQUEST");
        assertThat(search.inputs).isEmpty();
    }

    @Test
    void showsTheSearchServicesRefusalOfAQuery() {
        search.hooks.failOnce(
                "search", Status.INVALID_ARGUMENT.withDescription("The cursor is invalid."));

        Api.Response response =
                api.request("GET", "/search").query("q", "zebra").query("after", "forged").send();

        expectError(response, 400, "BAD_USER_INPUT", "The cursor is invalid.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNAVAILABLE", "DEADLINE_EXCEEDED"})
    void answersServiceUnavailableWhileSearchIsDown(String code) {
        search.hooks.failOnce(
                "search", Status.fromCode(Status.Code.valueOf(code)).withDescription("down"));

        expectError(
                search("zebra"),
                503,
                "SERVICE_UNAVAILABLE",
                "Search is unavailable right now. Try again in a moment.");
        // The rest of the API goes on
        assertThat(api.get("/posts").status()).isEqualTo(200);
    }

    @Test
    void masksAnyOtherFailureOfTheSearchService() {
        search.hooks.failOnce("search", Status.INTERNAL.withDescription("boom"));

        expectError(search("zebra"), 500, "INTERNAL_SERVER_ERROR", "Unexpected error.");
    }

    @Test
    void limitsSearchesPerClientAddress() {
        RateLimit limit = RateLimit.SEARCH_PER_IP;
        redis.opsForValue()
                .set(
                        "gateway:ratelimit:" + limit.key() + ":10.0.8.1",
                        String.valueOf(limit.limit()),
                        limit.window());

        Api.Response limited =
                api.request("GET", "/search")
                        .query("q", "zebra")
                        .header("x-forwarded-for", "10.0.8.1")
                        .send();

        expectError(limited, 429, "TOO_MANY_REQUESTS", "Too many attempts. Try again later.");
        assertThat(Integer.parseInt(limited.header("retry-after"))).isPositive();
        assertThat(search.inputs).isEmpty();
        assertThat(
                        api.request("GET", "/search")
                                .query("q", "zebra")
                                .header("x-forwarded-for", "10.0.8.2")
                                .send()
                                .status())
                .isEqualTo(200);
    }
}
