package com.benjsicam.blog.gateway.testing;

import com.benjsicam.blog.platform.grpc.GrpcMetadataKeys;
import com.benjsicam.blog.proto.comment.Comment;
import com.benjsicam.blog.proto.comment.CommentEdge;
import com.benjsicam.blog.proto.comment.CommentsServiceGrpc.CommentsServiceImplBase;
import com.benjsicam.blog.proto.comment.CreateCommentInput;
import com.benjsicam.blog.proto.comment.FindCommentsPayload;
import com.benjsicam.blog.proto.comment.PostVisibility;
import com.benjsicam.blog.proto.comment.UpdateCommentInput;
import com.benjsicam.blog.proto.commons.Count;
import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.mailer.MailerServiceGrpc.MailerServiceImplBase;
import com.benjsicam.blog.proto.mailer.SendMailInput;
import com.benjsicam.blog.proto.mailer.SendMailPayload;
import com.benjsicam.blog.proto.post.CreatePostInput;
import com.benjsicam.blog.proto.post.FindPostsPayload;
import com.benjsicam.blog.proto.post.Post;
import com.benjsicam.blog.proto.post.PostEdge;
import com.benjsicam.blog.proto.post.PostsServiceGrpc.PostsServiceImplBase;
import com.benjsicam.blog.proto.post.UpdatePostInput;
import com.benjsicam.blog.proto.search.SearchInput;
import com.benjsicam.blog.proto.search.SearchPayload;
import com.benjsicam.blog.proto.search.SearchServiceGrpc.SearchServiceImplBase;
import com.benjsicam.blog.proto.user.CreateUserInput;
import com.benjsicam.blog.proto.user.FindUsersPayload;
import com.benjsicam.blog.proto.user.UpdateUserInput;
import com.benjsicam.blog.proto.user.User;
import com.benjsicam.blog.proto.user.UserEdge;
import com.benjsicam.blog.proto.user.UsersServiceGrpc.UsersServiceImplBase;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.health.v1.HealthGrpc.HealthImplBase;
import io.grpc.stub.StreamObserver;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.grpc.server.GlobalServerInterceptor;

/**
 * In-memory stand-ins for the gRPC microservices, served in-process (see
 * {@code @AutoConfigureTestGrpcTransport}) on the channels of the gateway: users, posts, comments,
 * mailer and search, and each one's health.
 */
@TestConfiguration(proxyBeanMethods = false)
public class FakeBackends {

    /**
     * The user of the call (the gateway's {@code user} metadata), as the services read it to check
     * ownership.
     */
    static final Context.Key<String> USER = Context.key("user");

    @Bean
    @GlobalServerInterceptor
    ServerInterceptor userMetadata() {
        return new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(
                    ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
                String user = headers.get(GrpcMetadataKeys.USER);
                return Contexts.interceptCall(
                        Context.current().withValue(USER, user), call, headers, next);
            }
        };
    }

    @Bean
    FakeUsers fakeUsers() {
        return new FakeUsers();
    }

    @Bean
    FakePosts fakePosts() {
        return new FakePosts();
    }

    @Bean
    FakeComments fakeComments() {
        return new FakeComments();
    }

    @Bean
    FakeMailer fakeMailer() {
        return new FakeMailer();
    }

    @Bean
    FakeSearch fakeSearch() {
        return new FakeSearch();
    }

    @Bean
    FakeHealth fakeHealth() {
        return new FakeHealth();
    }

    /** Answers a unary call with what a supplier gives, or the status of the error it throws. */
    static <T> void answer(
            StreamObserver<T> observer, CallHooks hooks, String method, Supplier<T> response) {
        try {
            hooks.before(method);
            observer.onNext(response.get());
            observer.onCompleted();
        } catch (io.grpc.StatusRuntimeException e) {
            observer.onError(e);
        } catch (RuntimeException e) {
            observer.onError(Status.INTERNAL.withDescription(e.toString()).asRuntimeException());
        }
    }

    static Count count(int count) {
        return Count.newBuilder().setCount(count).build();
    }

    public static class FakeUsers extends UsersServiceImplBase {

        public final FakeTable<User> table = new FakeTable<>(User::newBuilder, Set.of("password"));
        public final CallHooks hooks = new CallHooks();

        public void reset() {
            table.reset();
            hooks.reset();
        }

        @Override
        public void findMany(Query request, StreamObserver<FindUsersPayload> observer) {
            table.record("findMany", request);
            answer(
                    observer,
                    hooks,
                    "findMany",
                    () -> {
                        FakeTable.Page<User> page = table.findMany(request);
                        FindUsersPayload.Builder payload =
                                FindUsersPayload.newBuilder().setPageInfo(page.pageInfo());
                        page.nodes()
                                .forEach(node ->
                                        payload.addEdges(
                                                UserEdge.newBuilder()
                                                        .setNode(node)
                                                        .setCursor(node.getId())));
                        return payload.build();
                    });
        }

        @Override
        public void findUnique(Id request, StreamObserver<User> observer) {
            table.record("findUnique", request);
            answer(observer, hooks, "findUnique", () -> table.findUnique(request.getId()));
        }

        @Override
        public void findFirst(Query request, StreamObserver<User> observer) {
            table.record("findFirst", request);
            answer(observer, hooks, "findFirst", () -> table.findFirst(request));
        }

        @Override
        public void count(Query request, StreamObserver<Count> observer) {
            table.record("count", request);
            answer(observer, hooks, "count", () -> FakeBackends.count(table.count(request)));
        }

        @Override
        public void create(CreateUserInput request, StreamObserver<User> observer) {
            table.record("create", request);
            answer(
                    observer,
                    hooks,
                    "create",
                    () -> {
                        requireNewEmail(request.getEmail(), null);
                        return table.create(request);
                    });
        }

        @Override
        public void update(UpdateUserInput request, StreamObserver<User> observer) {
            table.record("update", request);
            answer(
                    observer,
                    hooks,
                    "update",
                    () -> {
                        if (request.getData().hasEmail()) {
                            requireNewEmail(request.getData().getEmail(), request.getId());
                        }
                        return table.update(
                                request.getId(), request.getData(), request.getUpdateMask());
                    });
        }

        @Override
        public void deleteMany(Query request, StreamObserver<Count> observer) {
            table.record("deleteMany", request);
            answer(
                    observer,
                    hooks,
                    "deleteMany",
                    () -> FakeBackends.count(table.deleteMany(request)));
        }

        /** As the users service, whose emails are unique. */
        private void requireNewEmail(String email, String id) {
            boolean taken =
                    table.rows().stream()
                            .anyMatch(row ->
                                    email.equals(row.path("email").asString(""))
                                            && !row.path("id").asString("").equals(id));
            if (taken) {
                throw Status.ALREADY_EXISTS
                        .withDescription("Email already taken")
                        .asRuntimeException();
            }
        }
    }

    public static class FakePosts extends PostsServiceImplBase {

        public final FakeTable<Post> table = new FakeTable<>(Post::newBuilder, Set.of());
        public final CallHooks hooks = new CallHooks();

        public void reset() {
            table.reset();
            hooks.reset();
        }

        @Override
        public void findMany(Query request, StreamObserver<FindPostsPayload> observer) {
            table.record("findMany", request);
            answer(
                    observer,
                    hooks,
                    "findMany",
                    () -> {
                        FakeTable.Page<Post> page = table.findMany(request);
                        FindPostsPayload.Builder payload =
                                FindPostsPayload.newBuilder().setPageInfo(page.pageInfo());
                        page.nodes()
                                .forEach(node ->
                                        payload.addEdges(
                                                PostEdge.newBuilder()
                                                        .setNode(node)
                                                        .setCursor(node.getId())));
                        return payload.build();
                    });
        }

        @Override
        public void findUnique(Id request, StreamObserver<Post> observer) {
            table.record("findUnique", request);
            answer(observer, hooks, "findUnique", () -> table.findUnique(request.getId()));
        }

        @Override
        public void findFirst(Query request, StreamObserver<Post> observer) {
            table.record("findFirst", request);
            answer(observer, hooks, "findFirst", () -> table.findFirst(request));
        }

        @Override
        public void count(Query request, StreamObserver<Count> observer) {
            table.record("count", request);
            answer(observer, hooks, "count", () -> FakeBackends.count(table.count(request)));
        }

        @Override
        public void create(CreatePostInput request, StreamObserver<Post> observer) {
            table.record("create", request);
            answer(observer, hooks, "create", () -> table.create(request));
        }

        @Override
        public void update(UpdatePostInput request, StreamObserver<Post> observer) {
            table.record("update", request);
            answer(
                    observer,
                    hooks,
                    "update",
                    () ->
                            table.update(
                                    request.getId(), request.getData(), request.getUpdateMask()));
        }

        @Override
        public void deleteMany(Query request, StreamObserver<Count> observer) {
            table.record("deleteMany", request);
            answer(
                    observer,
                    hooks,
                    "deleteMany",
                    () -> FakeBackends.count(table.deleteMany(request)));
        }
    }

    public static class FakeComments extends CommentsServiceImplBase {

        public final FakeTable<Comment> table = new FakeTable<>(Comment::newBuilder, Set.of());
        public final CallHooks hooks = new CallHooks();

        public void reset() {
            table.reset();
            hooks.reset();
        }

        @Override
        public void findMany(Query request, StreamObserver<FindCommentsPayload> observer) {
            table.record("findMany", request);
            answer(
                    observer,
                    hooks,
                    "findMany",
                    () -> {
                        FakeTable.Page<Comment> page = table.findMany(request);
                        FindCommentsPayload.Builder payload =
                                FindCommentsPayload.newBuilder().setPageInfo(page.pageInfo());
                        page.nodes()
                                .forEach(node ->
                                        payload.addEdges(
                                                CommentEdge.newBuilder()
                                                        .setNode(node)
                                                        .setCursor(node.getId())));
                        return payload.build();
                    });
        }

        @Override
        public void findUnique(Id request, StreamObserver<Comment> observer) {
            table.record("findUnique", request);
            answer(observer, hooks, "findUnique", () -> table.findUnique(request.getId()));
        }

        @Override
        public void findFirst(Query request, StreamObserver<Comment> observer) {
            table.record("findFirst", request);
            answer(observer, hooks, "findFirst", () -> table.findFirst(request));
        }

        @Override
        public void count(Query request, StreamObserver<Count> observer) {
            table.record("count", request);
            answer(observer, hooks, "count", () -> FakeBackends.count(table.count(request)));
        }

        @Override
        public void create(CreateCommentInput request, StreamObserver<Comment> observer) {
            table.record("create", request);
            answer(observer, hooks, "create", () -> table.create(request));
        }

        @Override
        public void update(UpdateCommentInput request, StreamObserver<Comment> observer) {
            table.record("update", request);
            answer(
                    observer,
                    hooks,
                    "update",
                    () ->
                            table.update(
                                    request.getId(), request.getData(), request.getUpdateMask()));
        }

        @Override
        public void deleteMany(Query request, StreamObserver<Count> observer) {
            table.record("deleteMany", request);
            answer(
                    observer,
                    hooks,
                    "deleteMany",
                    () -> FakeBackends.count(table.deleteMany(request)));
        }

        /** Records, on every comment of the post, whether it is a draft and who wrote it. */
        @Override
        public void setPostVisibility(PostVisibility request, StreamObserver<Count> observer) {
            table.record("setPostVisibility", request);
            answer(
                    observer,
                    hooks,
                    "setPostVisibility",
                    () -> {
                        // As the comments service, which refuses a post or author left empty
                        if (request.getPost().isEmpty() || request.getAuthor().isEmpty()) {
                            throw Status.INVALID_ARGUMENT
                                    .withDescription("Invalid data.")
                                    .asRuntimeException();
                        }
                        int count = 0;
                        for (var row : table.rows()) {
                            if (request.getPost().equals(row.path("post").asString(""))) {
                                row.put("postDraft", request.getDraft());
                                row.put("postAuthor", request.getAuthor());
                                count++;
                            }
                        }
                        return FakeBackends.count(count);
                    });
        }
    }

    public static class FakeMailer extends MailerServiceImplBase {

        public final List<SendMailInput> sent = new CopyOnWriteArrayList<>();
        public final CallHooks hooks = new CallHooks();

        public void reset() {
            sent.clear();
            hooks.reset();
        }

        @Override
        public void send(SendMailInput request, StreamObserver<SendMailPayload> observer) {
            answer(
                    observer,
                    hooks,
                    "send",
                    () -> {
                        sent.add(request);
                        return SendMailPayload.newBuilder().setIsSent(true).build();
                    });
        }
    }

    public static class FakeSearch extends SearchServiceImplBase {

        public final List<SearchInput> inputs = new CopyOnWriteArrayList<>();
        public final CallHooks hooks = new CallHooks();
        public volatile SearchPayload payload = SearchPayload.getDefaultInstance();

        public void reset() {
            inputs.clear();
            hooks.reset();
            payload = SearchPayload.getDefaultInstance();
        }

        @Override
        public void search(SearchInput request, StreamObserver<SearchPayload> observer) {
            inputs.add(request);
            answer(observer, hooks, "search", () -> payload);
        }
    }

    public static class FakeHealth extends HealthImplBase {

        public final CallHooks hooks = new CallHooks();
        public volatile ServingStatus status = ServingStatus.SERVING;

        public void reset() {
            hooks.reset();
            status = ServingStatus.SERVING;
        }

        @Override
        public void check(
                HealthCheckRequest request, StreamObserver<HealthCheckResponse> observer) {
            answer(
                    observer,
                    hooks,
                    "check",
                    () -> HealthCheckResponse.newBuilder().setStatus(status).build());
        }
    }
}
