package com.benjsicam.blog.gateway.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.gateway.testing.Api;
import com.benjsicam.blog.gateway.testing.E2eTestBase;
import com.benjsicam.blog.gateway.testing.FakeTable;
import com.benjsicam.blog.proto.comment.PostVisibility;
import com.benjsicam.blog.proto.commons.Query;
import io.grpc.Status;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Posts and comments: writing them, the drafts only their author reads, deleting, limits and expansion. */
class PostsCommentsE2eIT extends E2eTestBase {

    private static final String JANE = "jane@example.com";
    private static final String RAFA = "rafa@example.com";

    private static JsonNode write(Api author, String title, boolean published) {
        return author.post("/posts", Map.of("title", title, "body", "Body", "published", published))
                .json();
    }

    private static JsonNode comment(Api author, JsonNode post, String text) {
        return author.post("/comments", Map.of("text", text, "postId", post.path("id").asString()))
                .json();
    }

    private static List<String> fieldOf(Api.Response response, String field) {
        return response.json()
                .path("data")
                .valueStream()
                .map(item -> item.path(field).asString())
                .sorted()
                .toList();
    }

    private static int count(Api client, String path) {
        return client.get(path).json().path("count").asInt();
    }

    private static Status unavailable() {
        return Status.UNAVAILABLE.withDescription("No connection established");
    }

    @Test
    void createsReadsUpdatesAndDeletesPostsAndComments() {
        JsonNode user = signupAndLogin(JANE);
        String userId = user.path("id").asString();

        Api.Response created =
                api.request("POST", "/posts")
                        .query("expand", "author")
                        .json(Map.of("title", "Hello", "body", "World", "published", true))
                        .send();
        JsonNode post = created.json();
        String postId = post.path("id").asString();

        assertThat(created.status()).isEqualTo(201);
        assertThat(post.propertyNames())
                .containsExactly(
                        "id",
                        "title",
                        "body",
                        "published",
                        "authorId",
                        "author",
                        "createdAt",
                        "updatedAt",
                        "version");
        assertThat(post.path("title").asString()).isEqualTo("Hello");
        assertThat(post.path("published").asBoolean()).isTrue();
        assertThat(post.path("authorId").asString()).isEqualTo(userId);
        // Others see the author without their email
        ObjectNode publicAuthor = (ObjectNode) user.deepCopy();
        publicAuthor.remove("email");
        assertThat(post.path("author")).isEqualTo(publicAuthor);

        Api.Response commented =
                api.request("POST", "/comments")
                        .query("expand", "author")
                        .query("expand", "post")
                        .json(Map.of("text", "Nice", "postId", postId))
                        .send();
        String commentId = commented.json().path("id").asString();

        assertThat(commented.status()).isEqualTo(201);
        assertThat(commented.json().path("authorId").asString()).isEqualTo(userId);
        assertThat(commented.json().path("postId").asString()).isEqualTo(postId);
        assertThat(commented.json().path("author").path("id").asString()).isEqualTo(userId);
        assertThat(commented.json().path("post").path("id").asString()).isEqualTo(postId);
        ObjectNode row = comments.table.rows().getFirst();
        assertThat(row.path("text").asString()).isEqualTo("Nice");
        assertThat(row.path("post").asString()).isEqualTo(postId);
        assertThat(row.path("author").asString()).isEqualTo(userId);

        Api visitor = browser();
        assertThat(visitor.get("/posts/" + postId).json().path("title").asString())
                .isEqualTo("Hello");
        assertThat(visitor.get("/posts/" + postId).json().has("author")).isFalse();
        assertThat(
                        fieldOf(
                                visitor.request("GET", "/posts/" + postId + "/comments")
                                        .query("q", "nice")
                                        .query("first", 1)
                                        .send(),
                                "text"))
                .containsExactly("Nice");
        assertThat(visitor.request("GET", "/posts").query("q", "hello").send().json().path("data"))
                .hasSize(1);
        assertThat(visitor.request("GET", "/posts/count").query("q", "hello").send().text())
                .isEqualTo("{\"count\":1}");
        assertThat(api.request("GET", "/me/posts").query("q", "hello").send().json().path("data"))
                .hasSize(1);
        assertThat(
                        visitor.request("GET", "/comments")
                                .query("q", "nice")
                                .send()
                                .json()
                                .path("data"))
                .hasSize(1);
        assertThat(visitor.request("GET", "/comments/count").query("q", "nice").send().text())
                .isEqualTo("{\"count\":1}");
        assertThat(
                        visitor.request("GET", "/comments/" + commentId)
                                .query("expand", "author")
                                .send()
                                .json()
                                .path("author")
                                .path("name")
                                .asString())
                .isEqualTo("Jane");

        // A client's where input is combined with the scoping condition, so it can't widen
        // /me/posts to other authors
        assertThat(
                        api.request("GET", "/me/posts")
                                .query(
                                        "where",
                                        Map.of(
                                                "authorId",
                                                Map.of("equals", UUID.randomUUID().toString())))
                                .send()
                                .json()
                                .path("data"))
                .isEmpty();

        JsonNode updatedPost = api.patch("/posts/" + postId, Map.of("title", "Hello again")).json();

        assertThat(updatedPost.path("title").asString()).isEqualTo("Hello again");
        assertThat(updatedPost.path("version").asInt()).isEqualTo(1);
        assertThat(
                        api.patch("/comments/" + commentId, Map.of("text", "Very nice"))
                                .json()
                                .path("text")
                                .asString())
                .isEqualTo("Very nice");

        assertThat(api.delete("/comments/" + commentId).status()).isEqualTo(204);
        assertThat(api.delete("/posts/" + postId).status()).isEqualTo(204);
        assertThat(posts.table.rows()).isEmpty();
        assertThat(comments.table.rows()).isEmpty();
    }

    @Test
    void refusesToChangeAnotherUsersPostOrComment() {
        Api owner = browser();
        signupAndLogin(owner, "owner@example.com");
        Api other = browser();
        signupAndLogin(other, "other@example.com");
        JsonNode post = write(owner, "Mine", true);
        JsonNode comment = comment(owner, post, "Mine");

        expectError(
                other.patch("/posts/" + post.path("id").asString(), Map.of("title", "Theirs")),
                403,
                "FORBIDDEN");
        expectError(
                other.patch("/comments/" + comment.path("id").asString(), Map.of("text", "Theirs")),
                403,
                "FORBIDDEN");
        expectError(
                other.delete("/posts/" + post.path("id").asString()),
                404,
                "NOT_FOUND",
                "Record not found.");
        expectError(
                other.delete("/comments/" + comment.path("id").asString()),
                404,
                "NOT_FOUND",
                "Record not found.");
        assertThat(posts.table.rows()).hasSize(1);
        assertThat(comments.table.rows()).hasSize(1);
    }

    @Nested
    class Drafts {

        private Api author;
        private JsonNode authorUser;
        private Api other;
        private JsonNode otherUser;

        @BeforeEach
        void signUp() {
            author = browser();
            authorUser = signupAndLogin(author, JANE);
            other = browser();
            otherUser = signupAndLogin(other, RAFA);
        }

        @Test
        void showsADraftToItsAuthorOnly() {
            JsonNode draft = write(author, "Draft", false);
            write(author, "Published", true);
            String authorPosts = "/users/" + authorUser.path("id").asString() + "/posts";

            assertThat(fieldOf(browser().get("/posts"), "title")).containsExactly("Published");
            assertThat(fieldOf(other.get("/posts"), "title")).containsExactly("Published");
            assertThat(fieldOf(author.get("/posts"), "title"))
                    .containsExactly("Draft", "Published");
            assertThat(fieldOf(other.get(authorPosts), "title")).containsExactly("Published");
            assertThat(fieldOf(author.get(authorPosts), "title"))
                    .containsExactly("Draft", "Published");
            assertThat(count(browser(), "/posts/count")).isEqualTo(1);
            assertThat(count(author, "/posts/count")).isEqualTo(2);

            String path = "/posts/" + draft.path("id").asString();
            expectError(browser().get(path), 404, "NOT_FOUND", "Record not found.");
            expectError(other.get(path), 404, "NOT_FOUND", "Record not found.");
            assertThat(author.get(path).json().path("title").asString()).isEqualTo("Draft");
        }

        @Test
        void asksForARefreshRatherThanHidingDraftsWhenTheAccessTokenIsNoLongerValid() {
            for (String path : List.of("/posts", "/posts/" + UUID.randomUUID(), "/comments")) {
                expectUnauthorized(
                        browser()
                                .request("GET", path)
                                .header("cookie", "access-token=expired")
                                .send());
            }
        }

        @Test
        void refusesACommentOnAnotherUsersDraftOrOnNoPost() {
            JsonNode draft = write(author, "Draft", false);

            for (String postId :
                    List.of(draft.path("id").asString(), UUID.randomUUID().toString())) {
                expectError(
                        other.post("/comments", Map.of("text", "Peek", "postId", postId)),
                        400,
                        "BAD_USER_INPUT",
                        "Post not found.");
            }

            assertThat(
                            author.post(
                                            "/comments",
                                            Map.of(
                                                    "text",
                                                    "Note to self",
                                                    "postId",
                                                    draft.path("id").asString()))
                                    .status())
                    .isEqualTo(201);
            ObjectNode row = comments.table.rows().getFirst();
            assertThat(comments.table.rows()).hasSize(1);
            assertThat(row.path("postDraft").asBoolean()).isTrue();
            assertThat(row.path("postAuthor").asString())
                    .isEqualTo(authorUser.path("id").asString());
        }

        @Test
        void hidesTheCommentsOfAPostWhileItIsADraftButFromItsAuthor() {
            JsonNode post = write(author, "Published", true);
            String postId = post.path("id").asString();
            JsonNode comment = comment(other, post, "Nice");

            assertThat(author.patch("/posts/" + postId, Map.of("published", false)).status())
                    .isEqualTo(200);

            List<Object> hidden = List.of(List.of(), List.of(), 0, 404);
            assertThat(visible(browser(), postId, comment)).isEqualTo(hidden);
            assertThat(visible(other, postId, comment)).isEqualTo(hidden);
            assertThat(visible(author, postId, comment))
                    .isEqualTo(List.of(List.of("Nice"), List.of("Nice"), 1, 200));
            assertThat(
                            fieldOf(
                                    other.get(
                                            "/users/"
                                                    + otherUser.path("id").asString()
                                                    + "/comments"),
                                    "text"))
                    .isEmpty();

            assertThat(author.patch("/posts/" + postId, Map.of("published", true)).status())
                    .isEqualTo(200);
            assertThat(visible(browser(), postId, comment))
                    .isEqualTo(List.of(List.of("Nice"), List.of("Nice"), 1, 200));
        }

        private List<Object> visible(Api client, String postId, JsonNode comment) {
            return List.of(
                    fieldOf(client.get("/comments"), "text"),
                    fieldOf(client.get("/posts/" + postId + "/comments"), "text"),
                    count(client, "/comments/count"),
                    client.get("/comments/" + comment.path("id").asString()).status());
        }

        @Test
        void showsTheCommentsAgainWhenThePostCannotBeUnpublished() {
            JsonNode post = write(author, "Published", true);
            comment(other, post, "Nice");
            posts.hooks.failOnce("update", unavailable());

            expectError(
                    author.patch(
                            "/posts/" + post.path("id").asString(), Map.of("published", false)),
                    500,
                    "INTERNAL_SERVER_ERROR");
            assertThat(
                            comments.table.calls("setPostVisibility").stream()
                                    .map(call -> ((PostVisibility) call.request()).getDraft()))
                    .containsExactly(true, false);
            assertThat(count(browser(), "/comments/count")).isEqualTo(1);
        }

        @Test
        void takesBackANewCommentThatCannotBeHiddenOnAPostUnpublishedMeanwhile() {
            JsonNode post = write(author, "Published", true);
            // Unpublished between createComment's look at the post and the comment's creation
            comments.hooks.runOnce(
                    "create",
                    () -> posts.table.row(post.path("id").asString()).put("published", false));
            comments.hooks.failOnce("setPostVisibility", unavailable());

            expectError(
                    other.post(
                            "/comments",
                            Map.of("text", "Too late", "postId", post.path("id").asString())),
                    500,
                    "INTERNAL_SERVER_ERROR");
            assertThat(comments.table.rows()).isEmpty();
        }

        @Test
        void hidesANewCommentOnAPostUnpublishedMeanwhile() {
            JsonNode post = write(author, "Published", true);
            comments.hooks.runOnce(
                    "create",
                    () -> posts.table.row(post.path("id").asString()).put("published", false));

            Api.Response created =
                    other.post(
                            "/comments",
                            Map.of("text", "Too late", "postId", post.path("id").asString()));

            assertThat(created.status()).isEqualTo(201);
            ObjectNode row = comments.table.rows().getFirst();
            assertThat(row.path("postDraft").asBoolean()).isTrue();
            assertThat(row.path("postAuthor").asString())
                    .isEqualTo(authorUser.path("id").asString());
            assertThat(count(browser(), "/comments/count")).isZero();
        }

        @Test
        void showsTheCommentsAgainWhenHidingThemFailsPartWay() {
            JsonNode post = write(author, "Published", true);
            String postId = post.path("id").asString();
            comment(other, post, "Nice");
            comments.hooks.runOnce(
                    "setPostVisibility",
                    () -> {
                        comments.table.rows().forEach(row -> row.put("postDraft", true));
                        throw unavailable().asRuntimeException();
                    });

            expectError(
                    author.patch("/posts/" + postId, Map.of("published", false)),
                    500,
                    "INTERNAL_SERVER_ERROR");
            assertThat(posts.table.row(postId).path("published").asBoolean()).isTrue();
            assertThat(count(browser(), "/comments/count")).isEqualTo(1);
        }

        @Test
        void hidesACommentCreatedWhileItsPostWasBeingUnpublished() {
            JsonNode post = write(author, "Published", true);
            String postId = post.path("id").asString();
            // Created between the hiding of the post's comments and the post's change, by someone
            // who found it
            // published
            posts.hooks.runOnce(
                    "update",
                    () ->
                            comments.table.insert(
                                    Map.of(
                                            "id",
                                            UUID.randomUUID().toString(),
                                            "text",
                                            "Meanwhile",
                                            "post",
                                            postId,
                                            "author",
                                            otherUser.path("id").asString(),
                                            "postDraft",
                                            false,
                                            "postAuthor",
                                            authorUser.path("id").asString(),
                                            "version",
                                            0)));

            assertThat(author.patch("/posts/" + postId, Map.of("published", false)).status())
                    .isEqualTo(200);
            assertThat(count(browser(), "/comments/count")).isZero();
        }

        @Test
        void takesBackANewCommentOnAPostDeletedMeanwhile() {
            JsonNode post = write(author, "Published", true);
            comments.hooks.runOnce("create", () -> posts.table.rows().clear());

            expectError(
                    other.post(
                            "/comments",
                            Map.of("text", "Too late", "postId", post.path("id").asString())),
                    400,
                    "BAD_USER_INPUT",
                    "Post not found.");
            assertThat(comments.table.rows()).isEmpty();
        }

        @Test
        void takesBackANewCommentWhenItsPostCannotBeReadAgain() {
            JsonNode post = write(author, "Published", true);
            posts.hooks.runOnce("findUnique", () -> {});
            posts.hooks.failOnce("findUnique", unavailable());

            expectError(
                    other.post(
                            "/comments",
                            Map.of("text", "Unsure", "postId", post.path("id").asString())),
                    500,
                    "INTERNAL_SERVER_ERROR");
            assertThat(comments.table.rows()).isEmpty();
        }

        @Test
        void showsANewCommentOnADraftPublishedMeanwhile() {
            JsonNode draft = write(author, "Draft", false);
            comments.hooks.runOnce(
                    "create",
                    () -> posts.table.row(draft.path("id").asString()).put("published", true));

            assertThat(
                            author.post(
                                            "/comments",
                                            Map.of(
                                                    "text",
                                                    "First",
                                                    "postId",
                                                    draft.path("id").asString()))
                                    .status())
                    .isEqualTo(201);
            assertThat(count(browser(), "/comments/count")).isEqualTo(1);
        }

        @Test
        void keepsANewCommentHiddenOnAPostPublishedMeanwhileWhenItCannotBeShown() {
            JsonNode draft = write(author, "Draft", false);
            comments.hooks.runOnce(
                    "create",
                    () -> posts.table.row(draft.path("id").asString()).put("published", true));
            comments.hooks.failOnce("setPostVisibility", unavailable());

            assertThat(
                            author.post(
                                            "/comments",
                                            Map.of(
                                                    "text",
                                                    "First",
                                                    "postId",
                                                    draft.path("id").asString()))
                                    .status())
                    .isEqualTo(201);
            assertThat(comments.table.rows()).hasSize(1);
        }

        @Test
        void doesNotHideTheCommentsOfAnotherUsersPost() {
            JsonNode post = write(author, "Published", true);
            comment(other, post, "Nice");

            assertThat(
                            other.patch(
                                            "/posts/" + post.path("id").asString(),
                                            Map.of("published", false))
                                    .status())
                    .isEqualTo(403);
            assertThat(comments.table.calls("setPostVisibility")).isEmpty();
            assertThat(count(browser(), "/comments/count")).isEqualTo(1);
        }

        @Test
        void deletesTheCommentsOfADeletedPost() {
            JsonNode post =
                    author.post(
                                    "/posts",
                                    Map.of("title", "Short lived", "body", "", "published", true))
                            .json();
            comment(other, post, "Gone soon");

            assertThat(author.delete("/posts/" + post.path("id").asString()).status())
                    .isEqualTo(204);
            assertThat(comments.table.rows()).isEmpty();
        }

        @Test
        void deletesEverythingAnAccountWroteWithItAndTheCommentsOthersLeftOnItsPosts() {
            JsonNode mine = write(author, "Mine", true);
            JsonNode theirs = write(other, "Theirs", true);
            comment(other, mine, "On mine");
            comment(author, theirs, "On theirs");
            comment(other, theirs, "Kept");

            Api.Response deleted = author.delete("/me");

            assertThat(deleted.status()).isEqualTo(204);
            assertThat(deleted.setCookie("access-token")).startsWith("access-token=;");
            assertThat(posts.table.rows().stream().map(row -> row.path("title").asString()))
                    .containsExactly("Theirs");
            assertThat(comments.table.rows().stream().map(row -> row.path("text").asString()))
                    .containsExactly("Kept");
            assertThat(users.table.rows().stream().map(row -> row.path("email").asString()))
                    .containsExactly(RAFA);
        }
    }

    @Nested
    class InputLimits {

        @BeforeEach
        void signUp() {
            signupAndLogin(JANE);
        }

        @Test
        void refusesAPostWithAnEmptyTitle() {
            expectError(
                    api.post("/posts", Map.of("title", "", "body", "Body", "published", true)),
                    400,
                    "BAD_REQUEST",
                    List.of("title size must be between 1 and 200"));
        }

        @Test
        void refusesAPostWithATitleThatIsTooLong() {
            expectError(
                    api.post(
                            "/posts",
                            Map.of("title", "a".repeat(201), "body", "Body", "published", true)),
                    400,
                    "BAD_REQUEST",
                    List.of("title size must be between 1 and 200"));
        }

        @Test
        void refusesAPostWithABodyThatIsTooLong() {
            expectError(
                    api.post(
                            "/posts",
                            Map.of("title", "Title", "body", "a".repeat(20001), "published", true)),
                    400,
                    "BAD_REQUEST",
                    List.of("body size must be between 0 and 20000"));
        }

        @Test
        void refusesAPostWithoutPublished() {
            expectError(
                    api.post("/posts", Map.of("title", "Title", "body", "Body")),
                    400,
                    "BAD_REQUEST",
                    List.of("published must not be null"));
        }

        @Test
        void refusesAnEmptyComment() {
            expectError(
                    api.post(
                            "/comments",
                            Map.of("text", "", "postId", UUID.randomUUID().toString())),
                    400,
                    "BAD_REQUEST",
                    List.of("text size must be between 1 and 2000"));
        }

        @Test
        void refusesACommentThatIsTooLong() {
            expectError(
                    api.post(
                            "/comments",
                            Map.of(
                                    "text",
                                    "a".repeat(2001),
                                    "postId",
                                    UUID.randomUUID().toString())),
                    400,
                    "BAD_REQUEST",
                    List.of("text size must be between 1 and 2000"));
        }

        @Test
        void refusesACommentOnAPostThatIsNotAUuid() {
            expectError(
                    api.post("/comments", Map.of("text", "Nice", "postId", "nope")),
                    400,
                    "BAD_REQUEST",
                    List.of("postId must be a valid UUID"));
        }

        @Test
        void refusesAPasswordOver72BytesRatherThanCuttingItShort() {
            // 37 characters, but 74 bytes
            Api.Response response =
                    browser()
                            .post(
                                    "/auth/signup",
                                    Map.of(
                                            "name",
                                            "Jane",
                                            "email",
                                            "jane2@example.com",
                                            "password",
                                            "é".repeat(37)));

            expectError(response, 400, "BAD_USER_INPUT", "Password must be at most 72 bytes.");
            assertThat(users.table.rows()).hasSize(1);
        }

        @Test
        void refusesASignupWithANameThatIsTooLong() {
            expectError(
                    browser()
                            .post(
                                    "/auth/signup",
                                    Map.of(
                                            "name",
                                            "a".repeat(101),
                                            "email",
                                            "jane2@example.com",
                                            "password",
                                            PASSWORD)),
                    400,
                    "BAD_REQUEST",
                    List.of("name size must be between 0 and 100"));
        }

        @Test
        void refusesASignupWithAnAgeOver150() {
            expectError(
                    browser()
                            .post(
                                    "/auth/signup",
                                    Map.of(
                                            "name",
                                            "Jane",
                                            "email",
                                            "jane2@example.com",
                                            "password",
                                            PASSWORD,
                                            "age",
                                            151)),
                    400,
                    "BAD_REQUEST",
                    List.of("age must be less than or equal to 150"));
        }
    }

    @Test
    void mapsTheFieldNamesOfTheApiToThoseOfTheServicesInFiltersAndOrders() {
        String authorId = UUID.randomUUID().toString();
        String postId = UUID.randomUUID().toString();

        api.request("GET", "/posts")
                .query(
                        "where",
                        Map.of(
                                "OR",
                                List.of(
                                        Map.of("authorId", Map.of("equals", authorId)),
                                        Map.of(
                                                "NOT",
                                                List.of(
                                                        Map.of(
                                                                "published",
                                                                Map.of("equals", false)))))))
                .query("orderBy", "[{\"authorId\":\"asc\",\"title\":\"desc\"}]")
                .send();
        api.request("GET", "/comments/count")
                .query(
                        "where",
                        Map.of(
                                "AND",
                                List.of(
                                        Map.of("postId", Map.of("in", List.of(postId))),
                                        Map.of(
                                                "authorId",
                                                Map.of("not", Map.of("equals", authorId))))))
                .send();

        Query postsQuery = (Query) posts.table.calls().getFirst().request();
        // Within what an anonymous reader may see: the published posts
        assertThat(json(postsQuery.getWhere()))
                .isEqualTo(
                        json(
                                "{\"AND\":[{\"published\":true},{\"OR\":[{\"author\":{\"equals\":\""
                                        + authorId
                                        + "\"}},{\"NOT\":[{\"published\":{\"equals\":false}}]}]}]}"));
        assertThat(postsQuery.getOrderBy())
                .isEqualTo("[{\"author\":\"asc\"},{\"title\":\"desc\"}]");
        // Within what an anonymous reader may see: the comments on published posts
        Query commentsQuery = (Query) comments.table.calls().getFirst().request();
        assertThat(json(commentsQuery.getWhere()))
                .isEqualTo(
                        json(
                                "{\"AND\":[{\"postDraft\":false},{\"AND\":[{\"post\":{\"in\":[\""
                                        + postId
                                        + "\"]}},{\"author\":{\"not\":{\"equals\":\""
                                        + authorId
                                        + "\"}}}]}]}"));
    }

    @Nested
    class Expand {

        private final List<String> userIds = ids("a", 3);
        private final List<String> postIds = ids("b", 6);
        private final List<String> commentIds = ids("c", 6);

        private static List<String> ids(String prefix, int count) {
            return IntStream.rangeClosed(1, count)
                    .mapToObj(index -> "00000000-0000-4000-8000-%s%011d".formatted(prefix, index))
                    .toList();
        }

        // Users, posts and comments, and no calls to the services yet
        @BeforeEach
        void seedRecords() {
            for (int i = 0; i < 3; i++) {
                seed(
                        users.table,
                        Map.of(
                                "id",
                                userIds.get(i),
                                "name",
                                "User " + (i + 1),
                                "email",
                                "user" + (i + 1) + "@example.com"));
            }
            for (int i = 0; i < 6; i++) {
                seed(
                        posts.table,
                        Map.of(
                                "id",
                                postIds.get(i),
                                "title",
                                "Post " + (i + 1),
                                "body",
                                "Body",
                                "published",
                                true,
                                "author",
                                userIds.get((i + 1) % 3)));
                seed(
                        comments.table,
                        Map.of(
                                "id",
                                commentIds.get(i),
                                "text",
                                "Comment " + (i + 1),
                                "post",
                                postIds.get(i),
                                "author",
                                userIds.get((i + 1) % 2)));
            }
        }

        @Test
        void loadsTheAuthorsOfAPageOfPostsWithOneCallToTheUsersService() {
            JsonNode data =
                    api.request("GET", "/posts")
                            .query("expand", "author")
                            .send()
                            .json()
                            .path("data");

            assertThat(
                            data.valueStream()
                                    .map(post ->
                                            post.path("title").asString()
                                                    + " by "
                                                    + post.path("author").path("name").asString()))
                    .containsExactly(
                            "Post 1 by User 2",
                            "Post 2 by User 3",
                            "Post 3 by User 1",
                            "Post 4 by User 2",
                            "Post 5 by User 3",
                            "Post 6 by User 1");
            assertThat(users.table.calls("findUnique")).isEmpty();
            List<FakeTable.Call> lookups = users.table.calls("findMany");
            assertThat(lookups).hasSize(1);
            Query lookup = (Query) lookups.getFirst().request();
            assertThat(lookup.getWhere())
                    .isEqualTo(
                            "{\"id\":{\"in\":[\""
                                    + userIds.get(1)
                                    + "\",\""
                                    + userIds.get(2)
                                    + "\",\""
                                    + userIds.get(0)
                                    + "\"]}}");
            assertThat(lookup.getTake()).isEqualTo(3);
        }

        @Test
        void loadsThePostsAndAuthorsOfAPageOfCommentsWithOneCallToEachService() {
            JsonNode first =
                    api.request("GET", "/comments")
                            .query("expand", "author,post")
                            .send()
                            .json()
                            .path("data")
                            .get(0);

            assertThat(first.path("id").asString()).isEqualTo(commentIds.getFirst());
            assertThat(first.path("post").path("title").asString()).isEqualTo("Post 1");
            assertThat(first.path("post").path("authorId").asString()).isEqualTo(userIds.get(1));
            assertThat(first.path("author").path("name").asString()).isEqualTo("User 2");
            assertThat(posts.table.calls("findUnique")).isEmpty();
            assertThat(posts.table.calls("findMany")).hasSize(1);
            assertThat(users.table.calls("findMany")).hasSize(1);
        }

        @Test
        void loadsNothingMoreWithoutExpand() {
            JsonNode first = api.get("/comments").json().path("data").get(0);

            assertThat(first)
                    .isEqualTo(
                            json(
                                    "{\"id\":\""
                                            + commentIds.getFirst()
                                            + "\",\"text\":\"Comment 1\",\"authorId\":\""
                                            + userIds.get(1)
                                            + "\",\"postId\":\""
                                            + postIds.getFirst()
                                            + "\",\"createdAt\":\""
                                            + now
                                            + "\",\"updatedAt\":\""
                                            + now
                                            + "\",\"version\":0}"));
            assertThat(users.table.calls()).isEmpty();
            assertThat(posts.table.calls("findMany")).isEmpty();
        }

        @Test
        void failsARequestWhoseRelatedRecordDoesNotExist() {
            seed(
                    posts.table,
                    Map.of(
                            "id",
                            UUID.randomUUID().toString(),
                            "title",
                            "Orphan",
                            "body",
                            "Body",
                            "published",
                            true,
                            "author",
                            UUID.randomUUID().toString()));

            expectError(
                    api.request("GET", "/posts").query("expand", "author").send(),
                    404,
                    "NOT_FOUND",
                    "Record not found.");
            // Every author in one batch, the missing one included
            assertThat(users.table.calls("findMany")).hasSize(1);
        }
    }
}
