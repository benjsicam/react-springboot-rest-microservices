package com.benjsicam.blog.posts;

import static com.benjsicam.blog.data.store.GrpcReplies.countOf;
import static com.benjsicam.blog.data.store.GrpcReplies.pageInfo;
import static com.benjsicam.blog.data.store.GrpcReplies.reply;
import static com.benjsicam.blog.data.store.GrpcReplies.replyFound;

import com.benjsicam.blog.data.errors.RecordNotFoundException;
import com.benjsicam.blog.data.query.Connection;
import com.benjsicam.blog.data.query.QueryArguments;
import com.benjsicam.blog.data.query.WhereTranslator;
import com.benjsicam.blog.data.store.RecordStore;
import com.benjsicam.blog.data.store.UpdateMask;
import com.benjsicam.blog.platform.grpc.GrpcMetadataKeys;
import com.benjsicam.blog.proto.commons.Count;
import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.post.CreatePostInput;
import com.benjsicam.blog.proto.post.FindPostsPayload;
import com.benjsicam.blog.proto.post.Post;
import com.benjsicam.blog.proto.post.PostEdge;
import com.benjsicam.blog.proto.post.PostsServiceGrpc;
import com.benjsicam.blog.proto.post.UpdatePostInput;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.Set;
import org.springframework.grpc.server.service.GrpcService;

/**
 * The PostsService: Prisma-style queries and writes on the posts. Only a post's author may update
 * it: the gateway sends the id of the user making the change in the {@code user} metadata.
 */
@GrpcService
public class PostsGrpcService extends PostsServiceGrpc.PostsServiceImplBase {

    /** The message of an update by someone other than the post's author. */
    public static final String NOT_ALLOWED = "You are not allowed to modify this post.";

    /** What an update may change. */
    static final Set<String> WRITABLE_FIELDS = Set.of("title", "body", "published", "author");

    private final RecordStore<PostEntity, Post> posts;

    public PostsGrpcService(RecordStore<PostEntity, Post> posts) {
        this.posts = posts;
    }

    @Override
    public void findMany(Query request, StreamObserver<FindPostsPayload> responseObserver) {
        Connection<Post> page = posts.findMany(QueryArguments.from(request));
        FindPostsPayload.Builder payload =
                FindPostsPayload.newBuilder().setPageInfo(pageInfo(page));
        page.edges()
                .forEach(edge ->
                        payload.addEdges(
                                PostEdge.newBuilder()
                                        .setNode(edge.node())
                                        .setCursor(edge.cursor())));
        reply(responseObserver, payload.build());
    }

    @Override
    public void findUnique(Id request, StreamObserver<Post> responseObserver) {
        replyFound(responseObserver, posts.findUnique(request.getId()));
    }

    @Override
    public void findFirst(Query request, StreamObserver<Post> responseObserver) {
        replyFound(responseObserver, posts.findFirst(QueryArguments.from(request)));
    }

    @Override
    public void count(Query request, StreamObserver<Count> responseObserver) {
        reply(
                responseObserver,
                countOf(posts.count(QueryArguments.parseWhere(request.getWhere()))));
    }

    @Override
    public void create(CreatePostInput request, StreamObserver<Post> responseObserver) {
        PostEntity post = new PostEntity();
        post.setTitle(request.getTitle());
        post.setBody(request.getBody().isEmpty() ? null : request.getBody());
        post.setPublished(request.getPublished());
        post.setAuthor(
                request.getAuthor().isEmpty() ? null : WhereTranslator.toUuid(request.getAuthor()));
        reply(responseObserver, posts.create(post));
    }

    @Override
    public void update(UpdatePostInput request, StreamObserver<Post> responseObserver) {
        Post current = posts.findUnique(request.getId()).orElseThrow(RecordNotFoundException::new);
        if (!current.getAuthor().equals(GrpcMetadataKeys.USER_CONTEXT.get())) {
            throw Status.PERMISSION_DENIED.withDescription(NOT_ALLOWED).asRuntimeException();
        }

        Post data = request.getData();
        Set<String> fields =
                UpdateMask.fieldsToChange(request.getUpdateMask(), data, WRITABLE_FIELDS);
        Post updated =
                posts.update(
                        request.getId(),
                        post -> {
                            if (fields.contains("title")) {
                                post.setTitle(data.getTitle());
                            }
                            if (fields.contains("body")) {
                                post.setBody(data.hasBody() ? data.getBody() : null);
                            }
                            if (fields.contains("published")) {
                                post.setPublished(data.hasPublished() ? data.getPublished() : null);
                            }
                            if (fields.contains("author")) {
                                post.setAuthor(
                                        data.hasAuthor()
                                                ? WhereTranslator.toUuid(data.getAuthor())
                                                : null);
                            }
                        });
        reply(responseObserver, updated);
    }

    @Override
    public void deleteMany(Query request, StreamObserver<Count> responseObserver) {
        reply(
                responseObserver,
                countOf(posts.deleteMany(QueryArguments.parseWhere(request.getWhere()))));
    }
}
