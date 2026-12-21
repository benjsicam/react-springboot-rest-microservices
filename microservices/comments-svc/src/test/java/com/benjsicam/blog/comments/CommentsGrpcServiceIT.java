package com.benjsicam.blog.comments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.platform.grpc.GrpcMetadataKeys;
import com.benjsicam.blog.proto.comment.Comment;
import com.benjsicam.blog.proto.comment.CommentsServiceGrpc;
import com.benjsicam.blog.proto.comment.CreateCommentInput;
import com.benjsicam.blog.proto.comment.PostVisibility;
import com.benjsicam.blog.proto.comment.UpdateCommentInput;
import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.search.ListChangesInput;
import com.benjsicam.blog.proto.search.SearchChange;
import com.benjsicam.blog.proto.search.SearchFeedServiceGrpc;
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
class CommentsGrpcServiceIT {

    private static final String ALICE = "0190a000-0000-7000-8000-00000000000a";
    private static final String BOB = "0190a000-0000-7000-8000-00000000000b";
    private static final String POST = "0190a000-0000-7000-8000-0000000000f1";
    private static final String OTHER_POST = "0190a000-0000-7000-8000-0000000000f2";

    @Autowired private GrpcChannelFactory channels;

    @Autowired private JdbcClient jdbc;

    private ManagedChannel channel;
    private CommentsServiceGrpc.CommentsServiceBlockingStub comments;

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM comments").update();
        jdbc.sql("DELETE FROM search_outbox").update();
        channel = channels.createChannel("comments");
        comments = CommentsServiceGrpc.newBlockingStub(channel);
    }

    @Test
    void createsAndFindsComments() {
        Comment comment = create("Nice post", BOB, POST, false, ALICE);

        assertThat(comment.getText()).isEqualTo("Nice post");
        assertThat(comment.getPostAuthor()).isEqualTo(ALICE);
        assertThat(comments.findUnique(Id.newBuilder().setId(comment.getId()).build()))
                .isEqualTo(comment);
        assertThat(
                        comments.findMany(
                                        Query.newBuilder()
                                                .setWhere("{\"post\":\"" + POST + "\"}")
                                                .build())
                                .getEdgesCount())
                .isEqualTo(1);
        assertThat(
                        comments.findFirst(
                                Query.newBuilder()
                                        .setWhere("{\"author\":\"" + BOB + "\"}")
                                        .build()))
                .isEqualTo(comment);
        assertThat(comments.count(Query.getDefaultInstance()).getCount()).isEqualTo(1);
    }

    @Test
    void letsOnlyTheAuthorEditTheText() {
        Comment comment = create("First", BOB, POST, false, ALICE);

        Comment edited =
                as(BOB).update(
                                UpdateCommentInput.newBuilder()
                                        .setId(comment.getId())
                                        .setData(Comment.newBuilder().setText("Edited"))
                                        .build());

        assertThat(edited.getText()).isEqualTo("Edited");
        assertThat(edited.getVersion()).isEqualTo(1);
        assertStatus(
                () ->
                        as(ALICE)
                                .update(
                                        UpdateCommentInput.newBuilder()
                                                .setId(comment.getId())
                                                .setData(Comment.newBuilder().setText("Not yours"))
                                                .build()),
                Status.Code.PERMISSION_DENIED,
                "You are not allowed to modify this comment.");
        assertStatus(
                () ->
                        as(BOB).update(
                                        UpdateCommentInput.newBuilder()
                                                .setId(comment.getId())
                                                .setUpdateMask(
                                                        com.google.protobuf.FieldMask.newBuilder()
                                                                .addPaths("post"))
                                                .build()),
                Status.Code.INVALID_ARGUMENT,
                "Invalid data.");
    }

    @Test
    void recordsThePostsVisibilityOnEveryCommentWithoutDatingIt() {
        Comment first = create("One", BOB, POST, false, ALICE);
        create("Two", ALICE, POST, false, null);
        create("Elsewhere", BOB, OTHER_POST, false, ALICE);
        comments.findUnique(Id.newBuilder().setId(first.getId()).build());

        int changed =
                comments.setPostVisibility(
                                PostVisibility.newBuilder()
                                        .setPost(POST)
                                        .setDraft(true)
                                        .setAuthor(ALICE)
                                        .build())
                        .getCount();
        int again =
                comments.setPostVisibility(
                                PostVisibility.newBuilder()
                                        .setPost(POST)
                                        .setDraft(true)
                                        .setAuthor(ALICE)
                                        .build())
                        .getCount();

        assertThat(changed).isEqualTo(2);
        assertThat(again).isZero();
        Comment hidden = comments.findUnique(Id.newBuilder().setId(first.getId()).build());
        assertThat(hidden.getPostDraft()).isTrue();
        assertThat(hidden.getUpdatedAt()).isEqualTo(first.getUpdatedAt());
        assertThat(hidden.getVersion()).isEqualTo(first.getVersion());
        assertThat(
                        comments.count(Query.newBuilder().setWhere("{\"postDraft\":true}").build())
                                .getCount())
                .isEqualTo(2);
        assertStatus(
                () -> comments.setPostVisibility(PostVisibility.newBuilder().setPost(POST).build()),
                Status.Code.INVALID_ARGUMENT,
                "Invalid data.");
    }

    @Test
    void feedsTheSearchIndexCommentsOfDraftsAsDrafts() {
        create("Hidden", BOB, POST, true, ALICE);

        List<SearchChange> changes =
                SearchFeedServiceGrpc.newBlockingStub(channel)
                        .listChanges(ListChangesInput.getDefaultInstance())
                        .getChangesList();

        assertThat(changes).hasSize(1);
        assertThat(changes.getFirst().getDocument().getDraft()).isTrue();
        assertThat(changes.getFirst().getDocument().getOwner()).isEqualTo(ALICE);
        assertThat(changes.getFirst().getDocument().getPost()).isEqualTo(POST);
        assertThat(changes.getFirst().getDocument().getText()).isEqualTo("Hidden");
    }

    @Test
    void keepsCommentsWithoutTheirRelations() {
        Comment bare = comments.create(CreateCommentInput.newBuilder().build());
        Comment cleared =
                comments.create(
                        CreateCommentInput.newBuilder().setAuthor(BOB).setText("x").build());
        Comment withoutText =
                as(BOB).update(
                                UpdateCommentInput.newBuilder()
                                        .setId(cleared.getId())
                                        .setUpdateMask(
                                                com.google.protobuf.FieldMask.newBuilder()
                                                        .addPaths("text"))
                                        .build());
        List<SearchChange> changes =
                SearchFeedServiceGrpc.newBlockingStub(channel)
                        .listChanges(ListChangesInput.getDefaultInstance())
                        .getChangesList();

        assertThat(bare.hasAuthor()).isFalse();
        assertThat(bare.hasPost()).isFalse();
        assertThat(bare.hasPostAuthor()).isFalse();
        assertThat(bare.getText()).isEmpty();
        assertThat(withoutText.hasText()).isFalse();
        assertThat(changes.getFirst().getDocument().getAuthor()).isEmpty();
        assertThat(changes.getLast().getDocument().getText()).isEmpty();
        assertStatus(
                () ->
                        comments.setPostVisibility(
                                PostVisibility.newBuilder().setAuthor(ALICE).build()),
                Status.Code.INVALID_ARGUMENT,
                "Invalid data.");
    }

    @Test
    void recordsTheVisibilityOfManyCommentsInBatches() {
        for (int index = 0; index < PostVisibilityService.BATCH_SIZE + 5; index++) {
            jdbc.sql(
                            "INSERT INTO comments (id, text, post, created_at, updated_at) "
                                    + "VALUES (gen_random_uuid(), 'c', CAST(:post AS uuid), now(), now())")
                    .param("post", POST)
                    .update();
        }

        int changed =
                comments.setPostVisibility(
                                PostVisibility.newBuilder()
                                        .setPost(POST)
                                        .setDraft(false)
                                        .setAuthor(ALICE)
                                        .build())
                        .getCount();

        assertThat(changed).isEqualTo(PostVisibilityService.BATCH_SIZE + 5);
    }

    @Test
    void deletesTheCommentsOfAPost() {
        create("One", BOB, POST, false, ALICE);
        create("Two", BOB, POST, false, ALICE);
        create("Three", BOB, OTHER_POST, false, ALICE);

        assertThat(
                        comments.deleteMany(
                                        Query.newBuilder()
                                                .setWhere("{\"post\":\"" + POST + "\"}")
                                                .build())
                                .getCount())
                .isEqualTo(2);
    }

    private Comment create(
            String text, String author, String post, boolean postDraft, String postAuthor) {
        CreateCommentInput.Builder input =
                CreateCommentInput.newBuilder()
                        .setText(text)
                        .setAuthor(author)
                        .setPost(post)
                        .setPostDraft(postDraft);
        if (postAuthor != null) {
            input.setPostAuthor(postAuthor);
        }
        return comments.create(input.build());
    }

    private CommentsServiceGrpc.CommentsServiceBlockingStub as(String user) {
        Metadata metadata = new Metadata();
        metadata.put(GrpcMetadataKeys.USER, user);
        return comments.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));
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
