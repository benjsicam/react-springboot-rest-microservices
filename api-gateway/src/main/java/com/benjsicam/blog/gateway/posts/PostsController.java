package com.benjsicam.blog.gateway.posts;

import com.benjsicam.blog.gateway.events.EventBus;
import com.benjsicam.blog.gateway.events.EventPayloads;
import com.benjsicam.blog.gateway.events.EventStreams;
import com.benjsicam.blog.gateway.expand.RecordExpander;
import com.benjsicam.blog.gateway.grpc.UserMetadata;
import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.http.ErrorMessages;
import com.benjsicam.blog.gateway.openapi.ApiErrors;
import com.benjsicam.blog.gateway.openapi.EventStream;
import com.benjsicam.blog.gateway.openapi.SignedIn;
import com.benjsicam.blog.gateway.posts.PostInputs.CreatePostRequest;
import com.benjsicam.blog.gateway.posts.PostInputs.PostCountQuery;
import com.benjsicam.blog.gateway.posts.PostInputs.PostExpandQuery;
import com.benjsicam.blog.gateway.posts.PostInputs.PostOrderByInput;
import com.benjsicam.blog.gateway.posts.PostInputs.PostWhereInput;
import com.benjsicam.blog.gateway.posts.PostInputs.PostsQuery;
import com.benjsicam.blog.gateway.posts.PostInputs.UpdatePostRequest;
import com.benjsicam.blog.gateway.query.CountDto;
import com.benjsicam.blog.gateway.query.Json;
import com.benjsicam.blog.gateway.query.JsonParams;
import com.benjsicam.blog.gateway.query.ListQueries;
import com.benjsicam.blog.gateway.query.PageInfoDto;
import com.benjsicam.blog.gateway.users.UserDto;
import com.benjsicam.blog.proto.comment.CommentsServiceGrpc.CommentsServiceBlockingStub;
import com.benjsicam.blog.proto.comment.PostVisibility;
import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.post.CreatePostInput;
import com.benjsicam.blog.proto.post.FindPostsPayload;
import com.benjsicam.blog.proto.post.Post;
import com.benjsicam.blog.proto.post.PostEdge;
import com.benjsicam.blog.proto.post.PostsServiceGrpc.PostsServiceBlockingStub;
import com.benjsicam.blog.proto.post.UpdatePostInput;
import com.google.protobuf.FieldMask;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.Optional;
import org.hibernate.validator.constraints.UUID;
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
import tools.jackson.databind.node.ObjectNode;

/**
 * The posts. Everyone reads the published ones; a draft is its author's alone, and so are the comments on it, which
 * are hidden from everyone else while the post is a draft.
 */
@RestController
@Tag(name = "posts")
public class PostsController {

    private static final Logger log = LoggerFactory.getLogger(PostsController.class);

    private final PostsServiceBlockingStub posts;
    private final CommentsServiceBlockingStub comments;
    private final RecordExpander expander;
    private final JsonParams jsonParams;
    private final EventBus eventBus;
    private final EventStreams eventStreams;

    public PostsController(
            PostsServiceBlockingStub posts,
            CommentsServiceBlockingStub comments,
            RecordExpander expander,
            JsonParams jsonParams,
            EventBus eventBus,
            EventStreams eventStreams) {
        this.posts = posts;
        this.comments = comments;
        this.expander = expander;
        this.jsonParams = jsonParams;
        this.eventBus = eventBus;
        this.eventStreams = eventStreams;
    }

    @GetMapping("/posts")
    @Operation(
            summary = "List posts",
            description =
                    "A page of the published posts, and the drafts of the signed-in user, searched by title with"
                            + " q. Filter with {\"published\":{\"equals\":true}} for the published ones only.")
    @SignedIn(optional = true)
    @ApiErrors(400)
    public PostsPage getPosts(
            @AuthenticationPrincipal UserDto viewer, @Valid @ParameterObject PostsQuery query) {
        return findPosts(query, PostAccess.visibleTo(viewer));
    }

    @GetMapping("/posts/count")
    @Operation(
            summary = "Count posts",
            description = "Counts the published posts, and the drafts of the signed-in user.")
    @SignedIn(optional = true)
    @ApiErrors(400)
    public CountDto getPostCount(
            @AuthenticationPrincipal UserDto viewer, @Valid @ParameterObject PostCountQuery query) {
        String where =
                ListQueries.where(
                        PostAccess.visibleTo(viewer),
                        ListQueries.search("title", query.q()),
                        renamed(jsonParams.object("where", query.where(), PostWhereInput.class)));
        return new CountDto(posts.count(ListQueries.count(where)).getCount());
    }

    @GetMapping("/posts/events")
    @Operation(
            summary = "Stream new posts",
            description =
                    "Server-Sent Events: a `post-added` event, whose data is the Post as JSON, each time a post is"
                            + " published (created published, or a draft published). Read it with EventSource.")
    @EventStream(event = EventBus.POST_ADDED, type = "Post")
    @ApiErrors(400)
    public ResponseEntity<SseEmitter> streamPosts(@Valid @ParameterObject PostExpandQuery query) {
        return eventStreams.open(
                EventBus.POST_ADDED,
                payload -> {
                    Post post = EventPayloads.read(payload, Post.newBuilder());
                    return Optional.of(expander.post(post, query.expand()));
                });
    }

    @GetMapping("/posts/{id}")
    @Operation(
            summary = "Get a post",
            description = "A draft only for its author: anyone else gets 404.")
    @SignedIn(optional = true)
    @ApiErrors({400, 404})
    public PostDto getPost(
            @AuthenticationPrincipal UserDto viewer,
            @PathVariable @UUID(message = ErrorMessages.UUID_EXPECTED) String id,
            @Valid @ParameterObject PostExpandQuery query) {
        Post post = posts.findUnique(Id.newBuilder().setId(id).build());
        if (!PostAccess.isVisibleTo(post, viewer)) {
            throw ApiError.notFound();
        }
        return expander.post(post, query.expand());
    }

    @GetMapping("/me/posts")
    @Operation(
            summary = "List the signed-in user's posts",
            description = "A page of their posts, drafts included.")
    @Tag(name = "me")
    @SignedIn
    @ApiErrors(400)
    public PostsPage getMyPosts(
            @AuthenticationPrincipal UserDto user, @Valid @ParameterObject PostsQuery query) {
        return findPosts(query, Json.object().put("author", user.id()));
    }

    @GetMapping("/users/{id}/posts")
    @Operation(
            summary = "List a user's posts",
            description =
                    "A page of the posts the user published, and their drafts too when they are the signed-in"
                            + " user.")
    @Tag(name = "users")
    @SignedIn
    @ApiErrors(400)
    public PostsPage getUserPosts(
            @AuthenticationPrincipal UserDto viewer,
            @PathVariable @UUID(message = ErrorMessages.UUID_EXPECTED) String id,
            @Valid @ParameterObject PostsQuery query) {
        ObjectNode scope = Json.object();
        scope.putArray("AND")
                .add(Json.object().put("author", id))
                .add(PostAccess.visibleTo(viewer));
        return findPosts(query, scope);
    }

    @PostMapping("/posts")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            summary = "Write a post",
            description = "A published post is announced on GET /posts/events.")
    @SignedIn
    @ApiErrors(400)
    public PostDto createPost(
            @AuthenticationPrincipal UserDto user,
            @Valid @RequestBody CreatePostRequest data,
            @Valid @ParameterObject PostExpandQuery query) {
        Post post =
                posts.create(
                        CreatePostInput.newBuilder()
                                .setTitle(data.title())
                                .setBody(data.body())
                                .setPublished(data.published())
                                .setAuthor(user.id())
                                .build());
        // The stream of new posts is open to everyone, so a draft must never reach it
        if (post.getPublished()) {
            eventBus.publish(EventBus.POST_ADDED, EventPayloads.write(post));
        }
        return expander.post(post, query.expand());
    }

    @PatchMapping("/posts/{id}")
    @Operation(
            summary = "Edit a post",
            description =
                    "Only its author may. A draft that this publishes is announced on GET /posts/events."
                            + " Unpublishing a post hides its comments from everyone but its author, until it is published"
                            + " again.")
    @SignedIn
    @ApiErrors({400, 403, 404})
    public PostDto updatePost(
            @AuthenticationPrincipal UserDto user,
            @PathVariable @UUID(message = ErrorMessages.UUID_EXPECTED) String id,
            @Valid @RequestBody UpdatePostRequest data,
            @Valid @ParameterObject PostExpandQuery query) {
        boolean publishing = Boolean.TRUE.equals(data.published());
        boolean unpublishing = Boolean.FALSE.equals(data.published());
        // A draft that this update publishes is announced then, as createPost announces a post
        // created published
        boolean wasDraft = publishing && isDraft(id);

        // The comments of a post that becomes a draft are hidden before it changes, and only when
        // the caller is its
        // author: if that fails, the post stays published, with its comments (shown again if some
        // were hidden)
        boolean hidingComments = false;
        boolean wasPublished = false;
        if (unpublishing) {
            Post current = posts.findUnique(Id.newBuilder().setId(id).build());
            if (current.getAuthor().equals(user.id())) {
                hidingComments = true;
                wasPublished = current.getPublished();
                try {
                    setCommentVisibility(id, true, user.id());
                } catch (RuntimeException e) {
                    if (wasPublished) {
                        showCommentsAgain(id, user.id());
                    }
                    throw e;
                }
            }
        }

        Post post;
        try {
            post = UserMetadata.onBehalfOf(posts, user.id()).update(updateOf(id, data));
        } catch (RuntimeException e) {
            // The post did not change: its comments, hidden for it, are shown again
            if (wasPublished) {
                showCommentsAgain(id, user.id());
            }
            throw e;
        }

        // Hidden again once the post is a draft: a comment created meanwhile, by someone who found
        // the post
        // published, is hidden too. A failure is answered as one, so that the client retries: the
        // update is idempotent
        if (hidingComments && !post.getPublished()) {
            setCommentVisibility(id, true, user.id());
        }
        // Announced first: a retry after a failure below finds the post published already, and
        // would not announce
        // it. The post is saved by then, so a failure to announce it is logged
        if (wasDraft && post.getPublished()) {
            try {
                eventBus.publish(EventBus.POST_ADDED, EventPayloads.write(post));
            } catch (RuntimeException e) {
                log.atError()
                        .setCause(e)
                        .addKeyValue("postId", id)
                        .log("Failed to announce a published post");
            }
        }
        // Shown again once it is published. A failure is answered as one, so that the client
        // retries
        if (post.getPublished() && publishing) {
            setCommentVisibility(id, false, post.getAuthor());
        }
        return expander.post(post, query.expand());
    }

    @DeleteMapping("/posts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            summary = "Delete a post",
            description =
                    "Only its author may: the post of another user is answered as not found. Its comments are"
                            + " deleted with it.")
    @SignedIn
    @ApiErrors({400, 404})
    public void deletePost(
            @AuthenticationPrincipal UserDto user,
            @PathVariable @UUID(message = ErrorMessages.UUID_EXPECTED) String id) {
        String where = Json.write(Map.of("id", id, "author", user.id()));
        if (posts.deleteMany(Query.newBuilder().setWhere(where).build()).getCount() == 0) {
            throw ApiError.notFound();
        }
        try {
            comments.deleteMany(Query.newBuilder().setWhere(Json.whereEquals("post", id)).build());
        } catch (RuntimeException e) {
            log.atError()
                    .setCause(e)
                    .addKeyValue("postId", id)
                    .log("Failed to delete the comments of a deleted post");
        }
    }

    /** A page of the posts in {@code scope}, with the query's search, filter, order and expand. */
    private PostsPage findPosts(PostsQuery query, JsonNode scope) {
        String where =
                ListQueries.where(
                        scope,
                        ListQueries.search("title", query.q()),
                        renamed(jsonParams.object("where", query.where(), PostWhereInput.class)));
        String orderBy =
                ListQueries.orderBy(
                        jsonParams.list("orderBy", query.orderBy(), PostOrderByInput.class),
                        PostInputs.FIELD_NAMES);
        ListQueries.Page page =
                new ListQueries.Page(query.first(), query.last(), query.before(), query.after());
        FindPostsPayload payload = posts.findMany(ListQueries.findMany(where, orderBy, page));
        return new PostsPage(
                expander.posts(
                        payload.getEdgesList().stream().map(PostEdge::getNode).toList(),
                        query.expand()),
                PageInfoDto.from(payload.getPageInfo()));
    }

    private static JsonNode renamed(JsonNode where) {
        return ListQueries.renameWhere(where, PostInputs.FIELD_NAMES);
    }

    private boolean isDraft(String id) {
        String where = Json.write(Map.of("id", id, "published", false));
        return posts.count(Query.newBuilder().setWhere(where).build()).getCount() > 0;
    }

    private void setCommentVisibility(String post, boolean draft, String author) {
        comments.setPostVisibility(
                PostVisibility.newBuilder()
                        .setPost(post)
                        .setDraft(draft)
                        .setAuthor(author)
                        .build());
    }

    private void showCommentsAgain(String post, String author) {
        try {
            setCommentVisibility(post, false, author);
        } catch (RuntimeException e) {
            log.atError()
                    .setCause(e)
                    .addKeyValue("postId", post)
                    .log("Failed to show again the comments of a post that stayed published");
        }
    }

    private static UpdatePostInput updateOf(String id, UpdatePostRequest data) {
        Post.Builder changed = Post.newBuilder();
        FieldMask.Builder mask = FieldMask.newBuilder();
        if (data.title() != null) {
            changed.setTitle(data.title());
            mask.addPaths("title");
        }
        if (data.body() != null) {
            changed.setBody(data.body());
            mask.addPaths("body");
        }
        if (data.published() != null) {
            changed.setPublished(data.published());
            mask.addPaths("published");
        }
        return UpdatePostInput.newBuilder().setId(id).setData(changed).setUpdateMask(mask).build();
    }
}
