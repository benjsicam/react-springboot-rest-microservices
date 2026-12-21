package com.benjsicam.blog.posts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.platform.grpc.GrpcMetadataKeys;
import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.post.CreatePostInput;
import com.benjsicam.blog.proto.post.FindPostsPayload;
import com.benjsicam.blog.proto.post.Post;
import com.benjsicam.blog.proto.post.PostsServiceGrpc;
import com.benjsicam.blog.proto.post.UpdatePostInput;
import com.benjsicam.blog.proto.search.AckChangesInput;
import com.benjsicam.blog.proto.search.ListChangesInput;
import com.benjsicam.blog.proto.search.QueueReindexInput;
import com.benjsicam.blog.proto.search.SearchChange;
import com.benjsicam.blog.proto.search.SearchFeedServiceGrpc;
import com.google.protobuf.FieldMask;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.grpc.client.GrpcChannelFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@AutoConfigureTestGrpcTransport
@Import(TestcontainersConfiguration.class)
class PostsGrpcServiceIT {

    private static final String ALICE = "0190a000-0000-7000-8000-00000000000a";
    private static final String BOB = "0190a000-0000-7000-8000-00000000000b";

    @Autowired private GrpcChannelFactory channels;

    @Autowired private JdbcClient jdbc;

    private ManagedChannel channel;
    private PostsServiceGrpc.PostsServiceBlockingStub posts;

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM posts").update();
        jdbc.sql("DELETE FROM search_outbox").update();
        channel = channels.createChannel("posts");
        posts = PostsServiceGrpc.newBlockingStub(channel);
    }

    @Test
    void createsAndFindsPosts() {
        Post draft = create("Draft", "Body", false, ALICE);
        Post published = create("Published", "", true, BOB);

        assertThat(draft.getPublished()).isFalse();
        assertThat(published.hasBody()).isFalse();
        assertThat(posts.findUnique(Id.newBuilder().setId(draft.getId()).build())).isEqualTo(draft);
        FindPostsPayload page =
                posts.findMany(Query.newBuilder().setWhere("{\"published\":true}").build());
        assertThat(page.getEdgesList())
                .extracting(edge -> edge.getNode().getTitle())
                .containsExactly("Published");
        assertThat(
                        posts.count(
                                        Query.newBuilder()
                                                .setWhere("{\"author\":\"" + ALICE + "\"}")
                                                .build())
                                .getCount())
                .isEqualTo(1);
        assertThat(
                        posts.findFirst(
                                        Query.newBuilder()
                                                .setWhere("{\"title\":{\"startsWith\":\"Pub\"}}")
                                                .addSelect("title")
                                                .build())
                                .hasAuthor())
                .isFalse();
    }

    @Test
    void letsOnlyTheAuthorUpdateAPost() {
        Post post = create("Title", "Body", false, ALICE);

        Post updated =
                as(ALICE)
                        .update(
                                UpdatePostInput.newBuilder()
                                        .setId(post.getId())
                                        .setData(
                                                Post.newBuilder()
                                                        .setTitle("New title")
                                                        .setPublished(true))
                                        .build());
        Post withoutBody =
                as(ALICE)
                        .update(
                                UpdatePostInput.newBuilder()
                                        .setId(post.getId())
                                        .setUpdateMask(FieldMask.newBuilder().addPaths("body"))
                                        .build());

        assertThat(updated.getTitle()).isEqualTo("New title");
        assertThat(updated.getPublished()).isTrue();
        assertThat(updated.getBody()).isEqualTo("Body");
        assertThat(withoutBody.hasBody()).isFalse();
        assertThat(withoutBody.getVersion()).isEqualTo(2);
        assertStatus(
                () ->
                        as(BOB).update(
                                        UpdatePostInput.newBuilder()
                                                .setId(post.getId())
                                                .setData(Post.newBuilder().setTitle("Mine now"))
                                                .build()),
                Status.Code.PERMISSION_DENIED,
                "You are not allowed to modify this post.");
        assertStatus(
                () ->
                        posts.update(
                                UpdatePostInput.newBuilder()
                                        .setId(post.getId())
                                        .setData(Post.newBuilder().setTitle("Anonymous"))
                                        .build()),
                Status.Code.PERMISSION_DENIED,
                "You are not allowed to modify this post.");
        assertStatus(
                () ->
                        as(ALICE)
                                .update(
                                        UpdatePostInput.newBuilder()
                                                .setId("0190a000-0000-7000-8000-000000000009")
                                                .build()),
                Status.Code.NOT_FOUND,
                "Record not found.");
        Post moved =
                as(ALICE)
                        .update(
                                UpdatePostInput.newBuilder()
                                        .setId(post.getId())
                                        .setData(Post.newBuilder().setAuthor(BOB))
                                        .setUpdateMask(
                                                FieldMask.newBuilder()
                                                        .addPaths("author")
                                                        .addPaths("published"))
                                        .build());
        assertThat(moved.getAuthor()).isEqualTo(BOB);
        assertThat(moved.hasPublished()).isFalse();
    }

    @Test
    void deletesPostsMatchingAFilter() {
        create("One", null, true, ALICE);
        create("Two", null, true, ALICE);
        create("Three", null, true, BOB);

        int deleted =
                posts.deleteMany(
                                Query.newBuilder()
                                        .setWhere("{\"author\":\"" + ALICE + "\"}")
                                        .build())
                        .getCount();

        assertThat(deleted).isEqualTo(2);
        assertThat(posts.count(Query.getDefaultInstance()).getCount()).isEqualTo(1);
    }

    @Test
    void feedsTheSearchIndexDraftsAsTheirAuthorsOwn() {
        Post draft = create("Draft", "Secret", false, ALICE);
        create("Published", "Public", true, BOB);
        SearchFeedServiceGrpc.SearchFeedServiceBlockingStub feed =
                SearchFeedServiceGrpc.newBlockingStub(channel);

        List<SearchChange> changes =
                feed.listChanges(ListChangesInput.newBuilder().setPageSize(10).build())
                        .getChangesList();

        assertThat(changes).hasSize(2);
        assertThat(changes.get(0).getDocument().getDraft()).isTrue();
        assertThat(changes.get(0).getDocument().getOwner()).isEqualTo(ALICE);
        assertThat(changes.get(0).getDocument().getBody()).isEqualTo("Secret");
        assertThat(changes.get(1).getDocument().getDraft()).isFalse();

        feed.ackChanges(
                AckChangesInput.newBuilder()
                        .addSequences(changes.get(0).getSequence())
                        .addSequences(changes.get(1).getSequence())
                        .build());
        posts.deleteMany(Query.newBuilder().setWhere("{\"id\":\"" + draft.getId() + "\"}").build());
        List<SearchChange> afterDelete =
                feed.listChanges(ListChangesInput.getDefaultInstance()).getChangesList();
        assertThat(afterDelete).hasSize(1);
        assertThat(afterDelete.getFirst().hasDocument()).isFalse();
        assertThat(feed.queueReindex(QueueReindexInput.getDefaultInstance()).getLastSequence())
                .isGreaterThan(afterDelete.getFirst().getSequence());
    }

    @Test
    void keepsPostsWithoutAnAuthorOrBody() {
        Post orphan = posts.create(CreatePostInput.newBuilder().setTitle("Orphan").build());
        List<SearchChange> changes =
                SearchFeedServiceGrpc.newBlockingStub(channel)
                        .listChanges(ListChangesInput.getDefaultInstance())
                        .getChangesList();

        assertThat(orphan.hasAuthor()).isFalse();
        assertThat(orphan.hasBody()).isFalse();
        assertThat(changes.getFirst().getDocument().getAuthor()).isEmpty();
        assertThat(changes.getFirst().getDocument().getBody()).isEmpty();
        assertThat(changes.getFirst().getDocument().getDraft()).isTrue();
        // No one is its author, so no one may update it
        assertStatus(
                () ->
                        as(ALICE)
                                .update(
                                        UpdatePostInput.newBuilder()
                                                .setId(orphan.getId())
                                                .setData(Post.newBuilder().setTitle("Mine"))
                                                .build()),
                Status.Code.PERMISSION_DENIED,
                "You are not allowed to modify this post.");
        assertThat(
                        PostMapper.toMessage(entityWithNullPublished(), java.util.Set.of())
                                .hasPublished())
                .isFalse();
    }

    private static PostEntity entityWithNullPublished() {
        PostEntity post =
                new PostEntity() {
                    @Override
                    public java.util.UUID getId() {
                        return java.util.UUID.fromString(ALICE);
                    }

                    @Override
                    public java.time.Instant getCreatedAt() {
                        return java.time.Instant.EPOCH;
                    }

                    @Override
                    public java.time.Instant getUpdatedAt() {
                        return java.time.Instant.EPOCH;
                    }
                };
        post.setTitle("Title");
        return post;
    }

    @Test
    void refusesAuthorsThatAreNotIds() {
        assertStatus(
                () -> create("Title", null, true, "not-a-uuid"),
                Status.Code.INVALID_ARGUMENT,
                "Invalid data.");
    }

    private Post create(String title, String body, boolean published, String author) {
        CreatePostInput.Builder input =
                CreatePostInput.newBuilder()
                        .setTitle(title)
                        .setPublished(published)
                        .setAuthor(author);
        if (body != null) {
            input.setBody(body);
        }
        return posts.create(input.build());
    }

    private PostsServiceGrpc.PostsServiceBlockingStub as(String user) {
        Metadata metadata = new Metadata();
        metadata.put(GrpcMetadataKeys.USER, user);
        return posts.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));
    }

    private static void assertStatus(Runnable call, Status.Code code, String message) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        StatusRuntimeException.class,
                        error -> {
                            assertThat(error.getStatus().getCode()).isEqualTo(code);
                            assertThat(error.getStatus().getDescription()).isEqualTo(message);
                        });
    }
}
