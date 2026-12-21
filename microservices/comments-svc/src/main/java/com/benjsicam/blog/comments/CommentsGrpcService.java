package com.benjsicam.blog.comments;

import static com.benjsicam.blog.data.store.GrpcReplies.countOf;
import static com.benjsicam.blog.data.store.GrpcReplies.pageInfo;
import static com.benjsicam.blog.data.store.GrpcReplies.reply;
import static com.benjsicam.blog.data.store.GrpcReplies.replyFound;

import com.benjsicam.blog.data.errors.ErrorMessages;
import com.benjsicam.blog.data.errors.RecordNotFoundException;
import com.benjsicam.blog.data.query.Connection;
import com.benjsicam.blog.data.query.QueryArguments;
import com.benjsicam.blog.data.query.WhereTranslator;
import com.benjsicam.blog.data.store.RecordStore;
import com.benjsicam.blog.data.store.UpdateMask;
import com.benjsicam.blog.platform.grpc.GrpcMetadataKeys;
import com.benjsicam.blog.proto.comment.Comment;
import com.benjsicam.blog.proto.comment.CommentEdge;
import com.benjsicam.blog.proto.comment.CommentsServiceGrpc;
import com.benjsicam.blog.proto.comment.CreateCommentInput;
import com.benjsicam.blog.proto.comment.FindCommentsPayload;
import com.benjsicam.blog.proto.comment.PostVisibility;
import com.benjsicam.blog.proto.comment.UpdateCommentInput;
import com.benjsicam.blog.proto.commons.Count;
import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.commons.Query;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.Set;
import java.util.UUID;
import org.springframework.grpc.server.service.GrpcService;

/**
 * The CommentsService: Prisma-style queries and writes on the comments. Only a comment's author may
 * update it, and only its text: a comment stays on its post and with its author, and its post's
 * visibility is setPostVisibility's to change, for every comment of the post at once.
 */
@GrpcService
public class CommentsGrpcService extends CommentsServiceGrpc.CommentsServiceImplBase {

    /** The message of an update by someone other than the comment's author. */
    public static final String NOT_ALLOWED = "You are not allowed to modify this comment.";

    /** What an update may change. */
    static final Set<String> WRITABLE_FIELDS = Set.of("text");

    private final RecordStore<CommentEntity, Comment> comments;
    private final PostVisibilityService visibility;

    public CommentsGrpcService(
            RecordStore<CommentEntity, Comment> comments, PostVisibilityService visibility) {
        this.comments = comments;
        this.visibility = visibility;
    }

    @Override
    public void findMany(Query request, StreamObserver<FindCommentsPayload> responseObserver) {
        Connection<Comment> page = comments.findMany(QueryArguments.from(request));
        FindCommentsPayload.Builder payload =
                FindCommentsPayload.newBuilder().setPageInfo(pageInfo(page));
        page.edges()
                .forEach(edge ->
                        payload.addEdges(
                                CommentEdge.newBuilder()
                                        .setNode(edge.node())
                                        .setCursor(edge.cursor())));
        reply(responseObserver, payload.build());
    }

    @Override
    public void findUnique(Id request, StreamObserver<Comment> responseObserver) {
        replyFound(responseObserver, comments.findUnique(request.getId()));
    }

    @Override
    public void findFirst(Query request, StreamObserver<Comment> responseObserver) {
        replyFound(responseObserver, comments.findFirst(QueryArguments.from(request)));
    }

    @Override
    public void count(Query request, StreamObserver<Count> responseObserver) {
        reply(
                responseObserver,
                countOf(comments.count(QueryArguments.parseWhere(request.getWhere()))));
    }

    @Override
    public void create(CreateCommentInput request, StreamObserver<Comment> responseObserver) {
        CommentEntity comment = new CommentEntity();
        comment.setText(request.getText());
        comment.setAuthor(uuidOrNull(request.getAuthor()));
        comment.setPost(uuidOrNull(request.getPost()));
        comment.setPostDraft(request.getPostDraft());
        comment.setPostAuthor(uuidOrNull(request.getPostAuthor()));
        reply(responseObserver, comments.create(comment));
    }

    @Override
    public void update(UpdateCommentInput request, StreamObserver<Comment> responseObserver) {
        Comment current =
                comments.findUnique(request.getId()).orElseThrow(RecordNotFoundException::new);
        if (!current.getAuthor().equals(GrpcMetadataKeys.USER_CONTEXT.get())) {
            throw Status.PERMISSION_DENIED.withDescription(NOT_ALLOWED).asRuntimeException();
        }

        Comment data = request.getData();
        Set<String> fields =
                UpdateMask.fieldsToChange(request.getUpdateMask(), data, WRITABLE_FIELDS);
        Comment updated =
                comments.update(
                        request.getId(),
                        comment -> {
                            if (fields.contains("text")) {
                                comment.setText(data.hasText() ? data.getText() : null);
                            }
                        });
        reply(responseObserver, updated);
    }

    @Override
    public void deleteMany(Query request, StreamObserver<Count> responseObserver) {
        reply(
                responseObserver,
                countOf(comments.deleteMany(QueryArguments.parseWhere(request.getWhere()))));
    }

    @Override
    public void setPostVisibility(PostVisibility request, StreamObserver<Count> responseObserver) {
        if (request.getPost().isEmpty() || request.getAuthor().isEmpty()) {
            throw Status.INVALID_ARGUMENT
                    .withDescription(ErrorMessages.INVALID_DATA)
                    .asRuntimeException();
        }
        int changed =
                visibility.setPostVisibility(
                        WhereTranslator.toUuid(request.getPost()),
                        request.getDraft(),
                        WhereTranslator.toUuid(request.getAuthor()));
        reply(responseObserver, countOf(changed));
    }

    private static UUID uuidOrNull(String id) {
        return id.isEmpty() ? null : WhereTranslator.toUuid(id);
    }
}
