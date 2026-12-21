package com.benjsicam.blog.gateway.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.gateway.testing.E2eTestBase;
import com.benjsicam.blog.gateway.testing.EventStreamReader;
import io.grpc.Status;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

/** The live streams of new posts and comments, as EventSource reads them. */
class EventStreamsE2eIT extends E2eTestBase {

    private final List<EventStreamReader> streams = new ArrayList<>();

    private EventStreamReader open(String path) {
        return open(path, Map.of());
    }

    private EventStreamReader open(String path, Map<String, String> headers) {
        EventStreamReader stream = EventStreamReader.open(url(path), headers);
        streams.add(stream);
        return stream;
    }

    @AfterEach
    void closeStreams() {
        streams.forEach(EventStreamReader::close);
        streams.clear();
    }

    private JsonNode createPost(String title, boolean published) {
        return api.post("/posts", Map.of("title", title, "body", "Post", "published", published))
                .json();
    }

    private int update(String id, Map<String, Object> changes) {
        return api.patch("/posts/" + id, changes).status();
    }

    /** The titles of the posts announced, up to the one titled "Last". */
    private static List<String> titlesUntilLast(EventStreamReader stream) {
        List<String> titles = new ArrayList<>();
        while (titles.isEmpty() || !titles.getLast().equals("Last")) {
            titles.add(stream.next().data().path("title").asString());
        }
        return titles;
    }

    @Test
    void streamsNewPublishedPostsNeverDraftsAndTheCommentsOfThePostItFollows() {
        signupAndLogin("jane@example.com");

        EventStreamReader postStream = open("/posts/events?expand=author");

        MediaType contentType = MediaType.parseMediaType(postStream.header("content-type"));
        assertThat(contentType.isCompatibleWith(MediaType.TEXT_EVENT_STREAM)).isTrue();
        assertThat(contentType.getCharset()).isEqualTo(StandardCharsets.UTF_8);
        assertThat(postStream.header("cache-control")).isEqualTo("no-cache, no-transform");
        assertThat(postStream.header("x-request-id")).matches("^[0-9a-f-]{36}$");
        // EventSource reconnects 3 seconds after the stream drops
        assertThat(postStream.nextBlock(Duration.ofSeconds(5))).containsEntry("retry", "3000");

        createPost("Draft", false);
        JsonNode live = createPost("Live", true);

        EventStreamReader.Event added = postStream.next();
        assertThat(added.event()).isEqualTo("post-added");
        assertThat(added.data().path("id").asString()).isEqualTo(live.path("id").asString());
        assertThat(added.data().path("title").asString()).isEqualTo("Live");
        assertThat(added.data().at("/author/name").asString()).isEqualTo("Jane");

        EventStreamReader commentStream =
                open("/posts/" + live.path("id").asString() + "/comments/events");

        api.post("/comments", Map.of("text", "Elsewhere", "postId", UUID.randomUUID().toString()));
        api.post("/comments", Map.of("text", "Here", "postId", live.path("id").asString()));

        EventStreamReader.Event comment = commentStream.next();
        assertThat(comment.event()).isEqualTo("comment-added");
        assertThat(comment.data().path("text").asString()).isEqualTo("Here");
        assertThat(comment.data().path("postId").asString()).isEqualTo(live.path("id").asString());
    }

    @Test
    void leavesOutTheCommentsOfOtherPostsAndOfDrafts() {
        signupAndLogin("jane@example.com");
        String draft = createPost("Draft", false).path("id").asString();
        String other = createPost("Other", true).path("id").asString();
        String followed = createPost("Followed", true).path("id").asString();
        EventStreamReader draftStream = open("/posts/" + draft + "/comments/events");
        EventStreamReader followedStream = open("/posts/" + followed + "/comments/events");

        api.post("/comments", Map.of("text", "On the draft", "postId", draft));
        api.post("/comments", Map.of("text", "On another post", "postId", other));
        api.post("/comments", Map.of("text", "Last", "postId", followed));

        assertThat(followedStream.next().data().path("text").asString()).isEqualTo("Last");
        // Even its author's stream does not show the comments of a draft: a stream has no viewer
        draftStream.expectNoEvent(Duration.ofMillis(300));
    }

    @Test
    void loadsAfreshForEachEvent() {
        JsonNode user = signupAndLogin("jane@example.com");
        EventStreamReader stream = open("/posts/events?expand=author");

        createPost("One", true);
        JsonNode first = stream.next().data();
        users.table.row(user.path("id").asString()).put("name", "Janet");
        createPost("Two", true);
        JsonNode second = stream.next().data();

        assertThat(List.of(first, second))
                .extracting(data ->
                        data.path("title").asString() + " by " + data.at("/author/name").asString())
                .containsExactly("One by Jane", "Two by Janet");
    }

    @Test
    void announcesAPostWhenItIsPublishedNeverWhileItIsADraft() {
        signupAndLogin("jane@example.com");
        EventStreamReader stream = open("/posts/events");

        String draft = createPost("Draft", false).path("id").asString();
        update(draft, Map.of("title", "Still a draft"));
        update(draft, Map.of("published", false));
        update(draft, Map.of("title", "Published", "published", true));
        // Already public: saving it as published again is not a new post
        update(draft, Map.of("published", true));

        String unpublished = createPost("Withdrawn", true).path("id").asString();
        update(unpublished, Map.of("published", false));
        update(unpublished, Map.of("title", "Republished", "published", true));

        createPost("Last", true);

        assertThat(titlesUntilLast(stream))
                .containsExactly("Published", "Withdrawn", "Republished", "Last");
    }

    @Test
    void announcesAPublishedDraftOnceEvenWhenItsCommentsCannotBeShownAtFirst() {
        signupAndLogin("jane@example.com");
        EventStreamReader stream = open("/posts/events");
        String draft = createPost("Draft", false).path("id").asString();
        comments.hooks.failOnce(
                "setPostVisibility",
                Status.UNAVAILABLE.withDescription("No connection established"));

        // The client retries the failed update: the post is published by then
        assertThat(update(draft, Map.of("title", "Published", "published", true))).isEqualTo(500);
        assertThat(update(draft, Map.of("published", true))).isEqualTo(200);
        createPost("Last", true);

        assertThat(titlesUntilLast(stream)).containsExactly("Published", "Last");
    }

    @Test
    void skipsAnEventWhoseRelatedRecordsCannotLoadAndCarriesOn() {
        signupAndLogin("jane@example.com");
        EventStreamReader stream = open("/posts/events?expand=author");
        users.hooks.failOnce(
                "findMany", Status.UNAVAILABLE.withDescription("No connection established"));

        createPost("Lost", true);
        createPost("Kept", true);

        assertThat(stream.next().data().path("title").asString()).isEqualTo("Kept");
    }

    @Test
    void sharesAStreamWithAnAllowedOriginOnly() {
        EventStreamReader allowed = open("/posts/events", Map.of("origin", ALLOWED_ORIGIN));
        EventStreamReader other = open("/posts/events", Map.of("origin", "https://evil.example"));

        assertThat(allowed.header("access-control-allow-origin")).isEqualTo(ALLOWED_ORIGIN);
        assertThat(other.header("access-control-allow-origin")).isNull();
    }

    @Test
    void refusesAnInvalidStreamBeforeOpeningIt() {
        expectError(
                api.request("GET", "/posts/events").query("expand", "comments").send(),
                400,
                "BAD_REQUEST");
        expectError(api.get("/posts/nope/comments/events"), 400, "BAD_REQUEST");
    }
}
