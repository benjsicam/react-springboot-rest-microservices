package com.benjsicam.blog.gateway.comments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.gateway.testing.FakeBackends.FakeComments;
import com.benjsicam.blog.gateway.testing.FakeBackends.FakePosts;
import com.benjsicam.blog.gateway.testing.FakeTable;
import com.benjsicam.blog.gateway.testing.LogCapture;
import com.benjsicam.blog.proto.comment.CommentsServiceGrpc;
import com.benjsicam.blog.proto.comment.PostVisibility;
import com.benjsicam.blog.proto.commons.Count;
import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.post.PostsServiceGrpc;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class CommentVisibilityBackfillTest {

    private static final Duration RETRY_DELAY = Duration.ofMillis(100);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final FakePosts posts = new FakePosts();
    private FakeComments comments = new FakeComments();
    private final LogCapture logs = LogCapture.of(CommentVisibilityBackfill.class);
    private Server server;
    private ManagedChannel channel;
    private CommentVisibilityBackfill backfill;

    /**
     * Serves the fake posts and comments services in-process, and makes a backfill that calls them.
     */
    private CommentVisibilityBackfill connect() throws IOException {
        String name = InProcessServerBuilder.generateName();
        server =
                InProcessServerBuilder.forName(name)
                        .directExecutor()
                        .addService(posts)
                        .addService(comments)
                        .build()
                        .start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();
        backfill =
                new CommentVisibilityBackfill(
                        CommentsServiceGrpc.newBlockingStub(channel),
                        PostsServiceGrpc.newBlockingStub(channel),
                        RETRY_DELAY);
        return backfill;
    }

    @AfterEach
    void disconnect() {
        logs.close();
        if (backfill != null) {
            backfill.stop();
        }
        if (channel != null) {
            channel.shutdownNow();
            server.shutdownNow();
        }
    }

    private static void add(FakeTable<?> table, String json) {
        table.insert(JSON.readValue(json, new TypeReference<Map<String, Object>>() {}));
    }

    private static JsonNode rows(FakeTable<?> table) {
        return JSON.valueToTree(table.rows());
    }

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }

    private static StatusRuntimeException unavailable() {
        return Status.UNAVAILABLE.withDescription("No connection established").asRuntimeException();
    }

    private void awaitDone() {
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .until(() ->
                        !logs.entries("Brought older comments in line with their posts").isEmpty());
    }

    /** The ids of the posts read. */
    private List<String> postsRead() {
        return posts.table.calls("findUnique").stream()
                .map(call -> ((Id) call.request()).getId())
                .toList();
    }

    @Test
    void recordsOnOlderCommentsWhetherTheirPostIsADraftAndWhoWroteItAndDeletesThoseOfADeletedPost()
            throws IOException {
        add(posts.table, "{\"id\":\"draft\",\"author\":\"alice\"}");
        add(posts.table, "{\"id\":\"published\",\"author\":\"bob\",\"published\":true}");
        add(comments.table, "{\"id\":\"c1\",\"post\":\"draft\",\"postAuthor\":null}");
        add(comments.table, "{\"id\":\"c2\",\"post\":\"draft\",\"postAuthor\":null}");
        add(comments.table, "{\"id\":\"c3\",\"post\":\"published\",\"postAuthor\":null}");
        add(comments.table, "{\"id\":\"c4\",\"post\":\"gone\",\"postAuthor\":null}");
        add(
                comments.table,
                "{\"id\":\"c5\",\"post\":\"published\",\"postDraft\":false,\"postAuthor\":\"bob\"}");
        add(comments.table, "{\"id\":\"c6\",\"postAuthor\":null}");

        connect().attempt();

        assertThat(rows(comments.table))
                .isEqualTo(
                        json(
                                """
                                [
                                  {"id": "c1", "post": "draft", "postAuthor": "alice", "postDraft": true},
                                  {"id": "c2", "post": "draft", "postAuthor": "alice", "postDraft": true},
                                  {"id": "c3", "post": "published", "postAuthor": "bob", "postDraft": false},
                                  {"id": "c5", "post": "published", "postDraft": false, "postAuthor": "bob"},
                                  {"id": "c6", "postAuthor": null}
                                ]\
                                """));
        assertThat(comments.table.calls().getFirst().request())
                .isEqualTo(
                        Query.newBuilder()
                                .setWhere("{\"postAuthor\":null}")
                                .setOrderBy("[{\"id\":\"asc\"}]")
                                .addSelect("id")
                                .addSelect("post")
                                .setTake(CommentVisibilityBackfill.PAGE_SIZE)
                                .build());
        assertThat(logs.entries("Brought older comments in line with their posts"))
                .singleElement()
                .satisfies(entry -> assertThat(entry.keyValues()).containsEntry("posts", 3));
    }

    @Test
    void doesNothingMoreThanOneQueryOnceEveryCommentHasItsPostAuthor() throws IOException {
        add(
                comments.table,
                "{\"id\":\"c1\",\"post\":\"p1\",\"postDraft\":false,\"postAuthor\":\"bob\"}");

        assertThat(connect().run()).isZero();
        assertThat(comments.table.calls())
                .extracting(FakeTable.Call::method)
                .containsExactly("findMany");
        assertThat(posts.table.calls()).isEmpty();
        assertThat(logs.entries()).isEmpty();
    }

    @Test
    void goesThroughEveryPageByIdPastCommentsThatStayWithoutTheirPostAuthor() throws IOException {
        // A comments service that does not record the author of p0's
        // comments, as one that never should
        comments =
                new FakeComments() {
                    @Override
                    public void setPostVisibility(
                            PostVisibility request, StreamObserver<Count> observer) {
                        if (request.getPost().equals("p0")) {
                            observer.onNext(Count.getDefaultInstance());
                            observer.onCompleted();
                        } else {
                            super.setPostVisibility(request, observer);
                        }
                    }
                };
        // A first page of comments that stay without their post
        // author, then the comments of other posts
        for (int i = 0; i < CommentVisibilityBackfill.PAGE_SIZE; i++) {
            add(
                    comments.table,
                    "{\"id\":\"c0-%03d\",\"post\":\"p0\",\"postAuthor\":null}".formatted(i));
        }
        for (int i = 1; i <= 5; i++) {
            add(
                    comments.table,
                    "{\"id\":\"cp%d\",\"post\":\"p%d\",\"postAuthor\":null}".formatted(i, i));
        }
        for (int i = 0; i <= 5; i++) {
            add(
                    posts.table,
                    "{\"id\":\"p%d\",\"author\":\"alice\",\"published\":true}".formatted(i));
        }

        assertThat(connect().run()).isEqualTo(6);
        assertThat(comments.table.calls("findMany"))
                .extracting(call -> json(((Query) call.request()).getWhere()))
                .containsExactly(
                        json("{\"postAuthor\":null}"),
                        json("{\"postAuthor\":null,\"id\":{\"gt\":\"c0-099\"}}"));
        assertThat(
                        comments.table.rows().stream()
                                .filter(row -> row.path("postAuthor").isNull())
                                .map(row -> row.path("post").asString()))
                .containsExactlyElementsOf(
                        Collections.nCopies(CommentVisibilityBackfill.PAGE_SIZE, "p0"));
    }

    @ParameterizedTest(name = "published at first: {0}")
    @ValueSource(booleans = {true, false})
    void writesAgainWhenThePostChangesBetweenItsReadAndTheWrite(boolean published)
            throws IOException {
        add(
                posts.table,
                "{\"id\":\"p1\",\"author\":\"alice\",\"published\":%s}".formatted(published));
        add(comments.table, "{\"id\":\"c1\",\"post\":\"p1\",\"postAuthor\":null}");
        // A publish or unpublish that runs right after the read: it changes
        // the post, then its comments' visibility
        comments.hooks.runOnce(
                "setPostVisibility",
                () -> {
                    posts.table.row("p1").put("published", !published);
                    comments.table.row("c1").put("postDraft", published).put("postAuthor", "alice");
                });

        connect().run();

        assertThat(comments.table.row("c1").path("postDraft").asBoolean()).isEqualTo(published);
        assertThat(comments.table.row("c1").path("postAuthor").asString()).isEqualTo("alice");
        // Read, read again after the write that it undid, and once more after writing again
        assertThat(postsRead()).containsExactly("p1", "p1", "p1");
    }

    @Test
    void stopsSendingRequestsOnceTheGatewayStops() throws IOException {
        add(posts.table, "{\"id\":\"p1\",\"author\":\"alice\",\"published\":true}");
        add(posts.table, "{\"id\":\"p2\",\"author\":\"alice\",\"published\":true}");
        add(comments.table, "{\"id\":\"c1\",\"post\":\"p1\",\"postAuthor\":null}");
        add(comments.table, "{\"id\":\"c2\",\"post\":\"p2\",\"postAuthor\":null}");
        CommentVisibilityBackfill backfill = connect();
        comments.hooks.runOnce("setPostVisibility", backfill::stop);

        backfill.run();

        assertThat(postsRead()).containsExactly("p1", "p1");
    }

    @Test
    void leavesAPostThatFailsForTheNextAttemptAndBringsTheOthersInLine() throws IOException {
        add(posts.table, "{\"id\":\"p1\",\"author\":\"alice\",\"published\":true}");
        add(posts.table, "{\"id\":\"p2\",\"author\":\"bob\",\"published\":true}");
        add(comments.table, "{\"id\":\"c1\",\"post\":\"p1\",\"postAuthor\":null}");
        add(comments.table, "{\"id\":\"c2\",\"post\":\"p2\",\"postAuthor\":null}");
        comments.hooks.failOnce(
                "setPostVisibility", Status.INVALID_ARGUMENT.withDescription("Invalid data."));
        CommentVisibilityBackfill backfill = connect();

        assertThatThrownBy(backfill::run)
                .hasMessage("Posts left to bring their comments in line with: 1");
        assertThat(rows(comments.table))
                .isEqualTo(
                        json(
                                """
                                [
                                  {"id": "c1", "post": "p1", "postAuthor": null},
                                  {"id": "c2", "post": "p2", "postAuthor": "bob", "postDraft": false}
                                ]\
                                """));
        assertThat(
                        logs.entries(
                                "Failed to bring the comments of a post in line with it; trying again later"))
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.keyValues()).containsEntry("post", "p1");
                    assertThat(Status.fromThrowable(entry.cause()).getCode())
                            .isEqualTo(Status.Code.INVALID_ARGUMENT);
                });
    }

    @Test
    void leavesTheCommentsOfAPostWithoutAnAuthorAsTheyAre() throws IOException {
        add(posts.table, "{\"id\":\"draft\"}");
        add(posts.table, "{\"id\":\"published\",\"published\":true}");
        add(comments.table, "{\"id\":\"c1\",\"post\":\"draft\",\"postAuthor\":null}");
        add(comments.table, "{\"id\":\"c2\",\"post\":\"published\",\"postAuthor\":null}");

        assertThat(connect().run()).isEqualTo(2);
        assertThat(rows(comments.table))
                .isEqualTo(
                        json(
                                """
                                [
                                  {"id": "c1", "post": "draft", "postAuthor": null},
                                  {"id": "c2", "post": "published", "postAuthor": null}
                                ]\
                                """));
        assertThat(logs.entries())
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.message())
                            .isEqualTo(
                                    "A draft without an author: its older comments are left as they are");
                    assertThat(entry.keyValues()).containsEntry("post", "draft");
                });
    }

    @Test
    void stopsAtOnceWhileAServiceIsDown() throws IOException {
        add(comments.table, "{\"id\":\"c1\",\"post\":\"p1\",\"postAuthor\":null}");
        add(comments.table, "{\"id\":\"c2\",\"post\":\"p2\",\"postAuthor\":null}");
        posts.hooks.fail("findUnique", Status.UNAVAILABLE);
        CommentVisibilityBackfill backfill = connect();

        assertThatThrownBy(backfill::run)
                .satisfies(error ->
                        assertThat(Status.fromThrowable(error).getCode())
                                .isEqualTo(Status.Code.UNAVAILABLE));
        assertThat(postsRead()).hasSize(1);
    }

    // When the post cannot be read back after a write, the write may have undone a publish or
    // unpublish that ran meanwhile, and the comments no longer lack their post author: the next
    // attempt must read that post back all the same.
    @Test
    void readsBackAtTheNextAttemptAPostThatItCouldNotReadBackAfterWriting() throws IOException {
        add(posts.table, "{\"id\":\"p1\",\"author\":\"alice\",\"published\":true}");
        add(comments.table, "{\"id\":\"c1\",\"post\":\"p1\",\"postAuthor\":null}");
        // An unpublish that runs right after the read: it changes the post, then hides its comments
        comments.hooks.runOnce(
                "setPostVisibility",
                () -> {
                    posts.table.row("p1").put("published", false);
                    comments.table.row("c1").put("postDraft", true).put("postAuthor", "alice");
                });
        // The read after the backfill's write, which shows them again, fails
        posts.hooks.runOnce("findUnique", () -> {});
        posts.hooks.runOnce(
                "findUnique",
                () -> {
                    throw unavailable();
                });

        connect().start();

        // Read, the read back that failed, then read, write and read back
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> postsRead().size() == 4);
        awaitDone();
        assertThat(comments.table.row("c1").path("postDraft").asBoolean()).isTrue();
        assertThat(comments.table.row("c1").path("postAuthor").asString()).isEqualTo("alice");
    }

    @Test
    void triesAgainLaterWhenAServiceFailsUntilTheGatewayStops() throws IOException {
        add(comments.table, "{\"id\":\"c1\",\"post\":\"p1\",\"postAuthor\":null}");
        add(posts.table, "{\"id\":\"p1\",\"author\":\"alice\",\"published\":true}");
        posts.hooks.runOnce(
                "findUnique",
                () -> {
                    throw unavailable();
                });
        CommentVisibilityBackfill backfill = connect();

        backfill.start();

        // The failure, then the read and the read again after writing
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> postsRead().size() == 3);
        awaitDone();
        assertThat(
                        logs.entries(
                                "Failed to bring older comments in line with their posts; trying again later"))
                .singleElement()
                .satisfies(entry ->
                        assertThat(Status.fromThrowable(entry.cause()).getCode())
                                .isEqualTo(Status.Code.UNAVAILABLE));
        assertThat(comments.table.row("c1").path("postDraft").asBoolean(true)).isFalse();
        assertThat(comments.table.row("c1").path("postAuthor").asString()).isEqualTo("alice");
        assertThat(backfill.isRunning()).isTrue();

        backfill.stop();

        assertThat(backfill.isRunning()).isFalse();
    }

    @Test
    void startsOnceTheGatewayIsReadyAndStopsWithIt() throws IOException {
        CommentVisibilityBackfill backfill = connect();
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.registerBean(CommentVisibilityBackfill.class, () -> backfill);
        context.refresh();

        assertThat(backfill.isRunning()).isFalse();

        context.publishEvent(
                new ApplicationReadyEvent(
                        new SpringApplication(), new String[0], context, Duration.ZERO));

        assertThat(backfill.isRunning()).isTrue();

        context.close();

        assertThat(backfill.isRunning()).isFalse();
    }

    @Test
    void triesNoMoreOnceTheGatewayStops() throws IOException, InterruptedException {
        add(comments.table, "{\"id\":\"c1\",\"post\":\"p1\",\"postAuthor\":null}");
        posts.hooks.fail("findUnique", Status.UNAVAILABLE);
        CommentVisibilityBackfill backfill = connect();

        backfill.start();
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> postsRead().size() == 2);
        backfill.stop();
        int reads = postsRead().size();
        Thread.sleep(RETRY_DELAY.multipliedBy(3));

        assertThat(postsRead()).hasSize(reads);
    }

    @Test
    void countsThePostsOfEveryAttempt() throws IOException {
        add(posts.table, "{\"id\":\"p1\",\"author\":\"alice\",\"published\":true}");
        add(posts.table, "{\"id\":\"p2\",\"author\":\"alice\",\"published\":true}");
        add(comments.table, "{\"id\":\"c1\",\"post\":\"p1\",\"postAuthor\":null}");
        add(comments.table, "{\"id\":\"c2\",\"post\":\"p2\",\"postAuthor\":null}");
        // p1 is read, written and read back: then the read of p2 fails, and the next attempt brings
        // p2 in line
        posts.hooks.runOnce("findUnique", () -> {});
        posts.hooks.runOnce("findUnique", () -> {});
        posts.hooks.runOnce(
                "findUnique",
                () -> {
                    throw unavailable();
                });

        connect().start();

        awaitDone();
        assertThat(
                        logs.entries(
                                "Failed to bring older comments in line with their posts; trying again later"))
                .hasSize(1);
        assertThat(logs.entries("Brought older comments in line with their posts"))
                .singleElement()
                .satisfies(entry -> assertThat(entry.keyValues()).containsEntry("posts", 2));
    }
}
