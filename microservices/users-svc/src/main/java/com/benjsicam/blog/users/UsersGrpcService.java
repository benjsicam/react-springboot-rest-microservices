package com.benjsicam.blog.users;

import static com.benjsicam.blog.data.store.GrpcReplies.countOf;
import static com.benjsicam.blog.data.store.GrpcReplies.pageInfo;
import static com.benjsicam.blog.data.store.GrpcReplies.reply;
import static com.benjsicam.blog.data.store.GrpcReplies.replyFound;

import com.benjsicam.blog.data.query.Connection;
import com.benjsicam.blog.data.query.QueryArguments;
import com.benjsicam.blog.data.store.RecordStore;
import com.benjsicam.blog.data.store.UpdateMask;
import com.benjsicam.blog.proto.commons.Count;
import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.user.CreateUserInput;
import com.benjsicam.blog.proto.user.FindUsersPayload;
import com.benjsicam.blog.proto.user.UpdateUserInput;
import com.benjsicam.blog.proto.user.User;
import com.benjsicam.blog.proto.user.UserEdge;
import com.benjsicam.blog.proto.user.UsersServiceGrpc;
import io.grpc.stub.StreamObserver;
import java.util.List;
import java.util.Set;
import org.springframework.grpc.server.service.GrpcService;

/**
 * The UsersService: Prisma-style queries and writes on the users. The gateway checks who may do
 * what; this service keeps the accounts. The password hash goes out in findFirst's answer, which
 * the gateway signs users in with, and in findMany's when the caller selects it; never in
 * findUnique's, nor in the cache.
 */
@GrpcService
public class UsersGrpcService extends UsersServiceGrpc.UsersServiceImplBase {

    /** What an update may change. */
    static final Set<String> WRITABLE_FIELDS = Set.of("name", "email", "password", "age");

    /** Every field of an account, its password hash included: findFirst's answer by default. */
    static final List<String> ALL_FIELDS =
            List.of("id", "name", "email", "password", "age", "createdAt", "updatedAt", "version");

    private final RecordStore<UserEntity, User> users;

    public UsersGrpcService(RecordStore<UserEntity, User> users) {
        this.users = users;
    }

    @Override
    public void findMany(Query request, StreamObserver<FindUsersPayload> responseObserver) {
        Connection<User> page = users.findMany(QueryArguments.from(request));
        FindUsersPayload.Builder payload =
                FindUsersPayload.newBuilder().setPageInfo(pageInfo(page));
        page.edges()
                .forEach(edge ->
                        payload.addEdges(
                                UserEdge.newBuilder()
                                        .setNode(edge.node())
                                        .setCursor(edge.cursor())));
        reply(responseObserver, payload.build());
    }

    @Override
    public void findUnique(Id request, StreamObserver<User> responseObserver) {
        replyFound(responseObserver, users.findUnique(request.getId()));
    }

    /** The first account that matches: the whole account, unless the caller selects fields. */
    @Override
    public void findFirst(Query request, StreamObserver<User> responseObserver) {
        Query query =
                request.getSelectCount() == 0
                        ? request.toBuilder().addAllSelect(ALL_FIELDS).build()
                        : request;
        replyFound(responseObserver, users.findFirst(QueryArguments.from(query)));
    }

    @Override
    public void count(Query request, StreamObserver<Count> responseObserver) {
        reply(
                responseObserver,
                countOf(users.count(QueryArguments.parseWhere(request.getWhere()))));
    }

    @Override
    public void create(CreateUserInput request, StreamObserver<User> responseObserver) {
        UserEntity user = new UserEntity();
        user.setName(request.getName());
        user.setEmail(request.getEmail());
        user.setPassword(request.getPassword());
        user.setAge(request.hasAge() ? request.getAge() : null);
        reply(responseObserver, users.create(user));
    }

    @Override
    public void update(UpdateUserInput request, StreamObserver<User> responseObserver) {
        User data = request.getData();
        Set<String> fields =
                UpdateMask.fieldsToChange(request.getUpdateMask(), data, WRITABLE_FIELDS);
        User updated =
                users.update(
                        request.getId(),
                        user -> {
                            if (fields.contains("name")) {
                                user.setName(data.hasName() ? data.getName() : null);
                            }
                            if (fields.contains("email")) {
                                user.setEmail(data.hasEmail() ? data.getEmail() : null);
                            }
                            if (fields.contains("password")) {
                                user.setPassword(data.hasPassword() ? data.getPassword() : null);
                            }
                            if (fields.contains("age")) {
                                user.setAge(data.hasAge() ? data.getAge() : null);
                            }
                        });
        reply(responseObserver, updated);
    }

    @Override
    public void deleteMany(Query request, StreamObserver<Count> responseObserver) {
        reply(
                responseObserver,
                countOf(users.deleteMany(QueryArguments.parseWhere(request.getWhere()))));
    }
}
