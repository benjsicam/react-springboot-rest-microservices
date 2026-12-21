package com.benjsicam.blog.gateway.comments;

import com.benjsicam.blog.gateway.comments.CommentInputs.CommentCountQuery;
import com.benjsicam.blog.gateway.comments.CommentInputs.CommentExpandQuery;
import com.benjsicam.blog.gateway.comments.CommentInputs.CommentOrderByInput;
import com.benjsicam.blog.gateway.comments.CommentInputs.CommentWhereInput;
import com.benjsicam.blog.gateway.comments.CommentInputs.CommentsQuery;
import com.benjsicam.blog.gateway.comments.CommentInputs.CreateCommentRequest;
import com.benjsicam.blog.gateway.comments.CommentInputs.UpdateCommentRequest;
import com.benjsicam.blog.gateway.events.EventBus;
import com.benjsicam.blog.gateway.events.EventPayloads;
import com.benjsicam.blog.gateway.events.EventStreams;
import com.benjsicam.blog.gateway.expand.RecordExpander;
import com.benjsicam.blog.gateway.grpc.GrpcErrors;
import com.benjsicam.blog.gateway.grpc.UserMetadata;
import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.http.ErrorMessages;
import com.benjsicam.blog.gateway.http.RecordId;
import com.benjsicam.blog.gateway.openapi.ApiErrors;
import com.benjsicam.blog.gateway.openapi.EventStream;
import com.benjsicam.blog.gateway.openapi.SignedIn;
import com.benjsicam.blog.gateway.posts.PostAccess;
import com.benjsicam.blog.gateway.query.CountDto;
import com.benjsicam.blog.gateway.query.Json;
import com.benjsicam.blog.gateway.query.JsonParams;
import com.benjsicam.blog.gateway.query.ListQueries;
import com.benjsicam.blog.gateway.query.PageInfoDto;
import com.benjsicam.blog.gateway.users.UserDto;
import com.benjsicam.blog.proto.comment.Comment;
import com.benjsicam.blog.proto.comment.CommentEdge;
import com.benjsicam.blog.proto.comment.CommentsServiceGrpc.CommentsServiceBlockingStub;
import com.benjsicam.blog.proto.comment.CreateCommentInput;
import com.benjsicam.blog.proto.comment.FindCommentsPayload;
import com.benjsicam.blog.proto.comment.PostVisibility;
import com.benjsicam.blog.proto.comment.UpdateCommentInput;
import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.post.Post;
import com.benjsicam.blog.proto.post.PostsServiceGrpc.PostsServiceBlockingStub;
import com.google.protobuf.FieldMask;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;

/** The comments on posts. The comments on a draft are its author's alone, as the draft is. */
@RestController
@Tag(name = "comments")
public class CommentsController {

    private static final Logger log = LoggerFactory.getLogger(CommentsController.class);

    private final CommentsServiceBlockingStub comments;
    private final PostsServiceBlockingStub posts;
    private final RecordExpander expander;
    private final JsonParams jsonParams;
    private final EventBus eventBus;
    private final EventStreams eventStreams;

    public CommentsController(
            CommentsServiceBlockingStub comments,
            PostsServiceBlockingStub posts,
            RecordExpander expander,
            JsonParams jsonParams,
            EventBus eventBus,
            EventStreams eventStreams) {
        this.comments = comments;
        this.posts = posts;
        this.expander = expander;
        this.jsonParams = jsonParams;
        this.eventBus = eventBus;
        this.eventStreams = eventStreams;
    }

    @GetMapping("/comments")
    @Operation(
            summary = "List comments",
            description =
                    "A page of comments, searched by text with q. The comments on a draft only for the draft's"
                            + " author.")
    @SignedIn(optional = true)
    @ApiErrors(400)
    public CommentsPage getComments(
            @AuthenticationPrincipal UserDto viewer, @Valid @ParameterObject CommentsQuery query) {
        return findComments(query, viewer, null);
    }

    @GetMapping("/comments/count")
    @Operation(
            summary = "Count comments",
            description = "Counts the comments on a draft only for the draft's author.")
    @SignedIn(optional = true)
    @ApiErrors(400)
    public CountDto getCommentCount(
            @AuthenticationPrincipal UserDto viewer,
            @Valid @ParameterObject CommentCountQuery query) {
        String where =
                ListQueries.where(
                        CommentAccess.visibleTo(viewer),
                        ListQueries.search("text", query.q()),
                        renamed(
                                jsonParams.object(
                                        "where", query.where(), CommentWhereInput.class)));
        return new CountDto(comments.count(ListQueries.count(where)).getCount());
    }

    @GetMapping("/comments/{id}")
    @Operation(
            summary = "Get a comment",
            description = "A comment on a draft only for the draft's author: anyone else gets 404.")
    @SignedIn(optional = true)
    @ApiErrors({400, 404})
    public CommentDto getComment(
            @AuthenticationPrincipal UserDto viewer,
            @PathVariable @RecordId(message = ErrorMessages.UUID_EXPECTED) String id,
            @Valid @ParameterObject CommentExpandQuery query) {
        Comment comment = comments.findUnique(Id.newBuilder().setId(id).build());
        if (!CommentAccess.isVisibleTo(comment, viewer)) {
            throw ApiError.notFound();
        }
        return expander.comment(comment, query.expand());
    }

    @GetMapping("/posts/{id}/comments")
    @Operation(
            summary = "List a post's comments",
            description = "The comments on a draft only for the draft's author.")
    @Tag(name = "posts")
    @SignedIn(optional = true)
    @ApiErrors(400)
    public CommentsPage getPostComments(
            @AuthenticationPrincipal UserDto viewer,
            @PathVariable @RecordId(message = ErrorMessages.UUID_EXPECTED) String id,
            @Valid @ParameterObject CommentsQuery query) {
        return findComments(query, viewer, Json.object().put("post", id));
    }

    @GetMapping("/posts/{id}/comments/events")
    @Operation(
            summary = "Stream a post's new comments",
            description =
                    "Server-Sent Events: a `comment-added` event, whose data is the Comment as JSON, each time"
                            + " someone comments on the post. Read it with EventSource. The stream is public, so it leaves out"
                            + " comments on a draft, which only the draft's author can read through the other endpoints.")
    @Tag(name = "posts")
    @EventStream(event = EventBus.COMMENT_ADDED, type = "Comment")
    @ApiErrors(400)
    public ResponseEntity<SseEmitter> streamPostComments(
            @PathVariable @RecordId(message = ErrorMessages.UUID_EXPECTED) String id,
            @Valid @ParameterObject CommentExpandQuery query) {
        return eventStreams.open(
                EventBus.COMMENT_ADDED,
                payload -> {
                    Comment comment = EventPayloads.read(payload, Comment.newBuilder());
                    // The stream is open to everyone: a comment on a draft is its author's alone
                    if (!comment.getPost().equals(id) || comment.getPostDraft()) {
                        return Optional.empty();
                    }
                    return Optional.of(expander.comment(comment, query.expand()));
                });
    }

    @GetMapping("/users/{id}/comments")
    @Operation(summary = "List a user's comments")
    @Tag(name = "users")
    @SignedIn
    @ApiErrors(400)
    public CommentsPage getUserComments(
            @AuthenticationPrincipal UserDto viewer,
            @PathVariable @RecordId(message = ErrorMessages.UUID_EXPECTED) String id,
            @Valid @ParameterObject CommentsQuery query) {
        return findComments(query, viewer, Json.object().put("author", id));
    }

    @PostMapping("/comments")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            summary = "Comment on a post",
            description = "Announced on the post's GET /posts/{id}/comments/events.")
    @SignedIn
    @ApiErrors(400)
    public CommentDto createComment(
            @AuthenticationPrincipal UserDto user,
            @Valid @RequestBody CreateCommentRequest data,
            @Valid @ParameterObject CommentExpandQuery query) {
        // Only on a post the user can see: a draft is its author's alone, and its comments would
        // show it with expand=post
        Optional<Post> post = GrpcErrors.ifFound(() -> posts.findUnique(idOf(data.postId())));
        if (post.isEmpty() || !PostAccess.isVisibleTo(post.get(), user)) {
            throw ApiError.userInput(ErrorMessages.POST_NOT_FOUND);
        }
        Comment comment =
                comments.create(
                        CreateCommentInput.newBuilder()
                                .setText(data.text())
                                .setPost(data.postId())
                                .setAuthor(user.id())
                                .setPostDraft(!post.get().getPublished())
                                .setPostAuthor(post.get().getAuthor())
                                .build());
        // The post may have been unpublished, or published, meanwhile: its comments were hidden or
        // shown before this one existed
        comment = recheckVisibility(comment);
        // The comment is saved by then: a failure to announce it is logged, so that a retry does
        // not post it twice
        try {
            eventBus.publish(EventBus.COMMENT_ADDED, EventPayloads.write(comment));
        } catch (RuntimeException e) {
            log.atError()
                    .setCause(e)
                    .addKeyValue("commentId", comment.getId())
                    .log("Failed to announce a new comment");
        }
        return expander.comment(comment, query.expand());
    }

    @PatchMapping("/comments/{id}")
    @Operation(summary = "Edit a comment", description = "Only its author may.")
    @SignedIn
    @ApiErrors({400, 403, 404})
    public CommentDto updateComment(
            @AuthenticationPrincipal UserDto user,
            @PathVariable @RecordId(message = ErrorMessages.UUID_EXPECTED) String id,
            @Valid @RequestBody UpdateCommentRequest data,
            @Valid @ParameterObject CommentExpandQuery query) {
        Comment.Builder changed = Comment.newBuilder();
        FieldMask.Builder mask = FieldMask.newBuilder();
        if (data.text() != null) {
            changed.setText(data.text());
            mask.addPaths("text");
        }
        Comment comment =
                UserMetadata.onBehalfOf(comments, user.id())
                        .update(
                                UpdateCommentInput.newBuilder()
                                        .setId(id)
                                        .setData(changed)
                                        .setUpdateMask(mask)
                                        .build());
        return expander.comment(comment, query.expand());
    }

    @DeleteMapping("/comments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            summary = "Delete a comment",
            description =
                    "Only its author may: the comment of another user is answered as not found.")
    @SignedIn
    @ApiErrors({400, 404})
    public void deleteComment(
            @AuthenticationPrincipal UserDto user,
            @PathVariable @RecordId(message = ErrorMessages.UUID_EXPECTED) String id) {
        String where = Json.write(Map.of("id", id, "author", user.id()));
        if (comments.deleteMany(Query.newBuilder().setWhere(where).build()).getCount() == 0) {
            throw ApiError.notFound();
        }
    }

    /**
     * Brings a new comment in line with its post, which may have changed between createComment's
     * look at it and the comment's creation: a post unpublished meanwhile hid its comments before
     * this one existed, and a draft published meanwhile showed them. A comment whose post can no
     * longer be read (deleted, or the posts service failing) is taken back, and so is one that
     * cannot be hidden on a draft, and the request fails, for the client to retry.
     */
    private Comment recheckVisibility(Comment comment) {
        Optional<Post> post;
        try {
            post = GrpcErrors.ifFound(() -> posts.findUnique(idOf(comment.getPost())));
        } catch (RuntimeException e) {
            takeBack(comment);
            throw e;
        }
        if (post.isEmpty()) {
            takeBack(comment);
            throw ApiError.userInput(ErrorMessages.POST_NOT_FOUND);
        }
        boolean draft = !post.get().getPublished();
        if (comment.getPostDraft() == draft) {
            return comment;
        }
        try {
            comments.setPostVisibility(
                    PostVisibility.newBuilder()
                            .setPost(post.get().getId())
                            .setDraft(draft)
                            .setAuthor(post.get().getAuthor())
                            .build());
            return comment.toBuilder().setPostDraft(draft).build();
        } catch (RuntimeException e) {
            // Left hidden on a post published meanwhile, the comment is its post author's alone
            // until the post changes again: logged. Left visible on a draft, it would show the
            // draft to others.
            if (!draft) {
                log.atError()
                        .setCause(e)
                        .addKeyValue("commentId", comment.getId())
                        .log("Failed to show a new comment on a post published meanwhile");
                return comment;
            }
            takeBack(comment);
            throw e;
        }
    }

    /** Deletes a new comment that must not stay (logged if that fails too). */
    private void takeBack(Comment comment) {
        try {
            comments.deleteMany(
                    Query.newBuilder().setWhere(Json.whereEquals("id", comment.getId())).build());
        } catch (RuntimeException e) {
            log.atError()
                    .setCause(e)
                    .addKeyValue("commentId", comment.getId())
                    .log("Failed to take back a new comment");
        }
    }

    /**
     * A page of the comments the viewer may read, within {@code scope} (such as a post), with the
     * query's options.
     */
    private CommentsPage findComments(CommentsQuery query, UserDto viewer, JsonNode scope) {
        String where =
                ListQueries.where(
                        scope,
                        CommentAccess.visibleTo(viewer),
                        ListQueries.search("text", query.q()),
                        renamed(
                                jsonParams.object(
                                        "where", query.where(), CommentWhereInput.class)));
        String orderBy =
                ListQueries.orderBy(
                        jsonParams.list("orderBy", query.orderBy(), CommentOrderByInput.class),
                        CommentInputs.FIELD_NAMES);
        ListQueries.Page page =
                new ListQueries.Page(query.first(), query.last(), query.before(), query.after());
        FindCommentsPayload payload = comments.findMany(ListQueries.findMany(where, orderBy, page));
        return new CommentsPage(
                expander.comments(
                        payload.getEdgesList().stream().map(CommentEdge::getNode).toList(),
                        query.expand()),
                PageInfoDto.from(payload.getPageInfo()));
    }

    private static JsonNode renamed(JsonNode where) {
        return ListQueries.renameWhere(where, CommentInputs.FIELD_NAMES);
    }

    private static Id idOf(String id) {
        return Id.newBuilder().setId(id).build();
    }
}
