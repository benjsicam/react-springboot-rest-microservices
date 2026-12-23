package com.benjsicam.blog.users;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.search.ListChangesInput;
import com.benjsicam.blog.proto.search.SearchChange;
import com.benjsicam.blog.proto.search.SearchFeedServiceGrpc;
import com.benjsicam.blog.proto.user.CreateUserInput;
import com.benjsicam.blog.proto.user.FindUsersPayload;
import com.benjsicam.blog.proto.user.UpdateUserInput;
import com.benjsicam.blog.proto.user.User;
import com.benjsicam.blog.proto.user.UserEdge;
import com.benjsicam.blog.proto.user.UsersServiceGrpc;
import com.google.protobuf.FieldMask;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.health.v1.HealthGrpc;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.grpc.client.GrpcChannelFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@AutoConfigureTestGrpcTransport
@Import(TestcontainersConfiguration.class)
class UsersGrpcServiceIT {

    @Autowired private GrpcChannelFactory channels;

    @Autowired private JdbcClient jdbc;

    @Autowired private StringRedisTemplate redis;

    private UsersServiceGrpc.UsersServiceBlockingStub users;

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM users").update();
        jdbc.sql("DELETE FROM search_outbox").update();
        redis.delete(redis.keys("users-svc:*"));
        ManagedChannel channel = channels.createChannel("users");
        users = UsersServiceGrpc.newBlockingStub(channel);
        for (String name : List.of("alice", "bob", "carol", "dave", "eve")) {
            users.create(
                    CreateUserInput.newBuilder()
                            .setName(name)
                            .setEmail(name + "@example.com")
                            .setPassword("$2b$10$hash-of-" + name)
                            .setAge(20 + name.length())
                            .build());
        }
    }

    @Test
    void createsUsersWithoutSendingTheirPasswordHash() {
        User user =
                users.create(
                        CreateUserInput.newBuilder()
                                .setName("frank")
                                .setEmail("frank@example.com")
                                .setPassword("$2b$10$hash")
                                .build());

        assertThat(user.getId()).hasSize(36);
        assertThat(user.hasPassword()).isFalse();
        assertThat(user.hasAge()).isFalse();
        assertThat(user.getVersion()).isZero();
        assertThat(users.findUnique(Id.newBuilder().setId(user.getId()).build())).isEqualTo(user);
        // The cached record holds no password hash either
        assertThat(redis.opsForValue().get("users-svc:user:v1:" + user.getId()))
                .doesNotContain("password");
    }

    @Test
    void sendsThePasswordHashFromFindFirstAndWhenSelected() {
        // The gateway signs users in with findFirst's whole account
        User account =
                users.findFirst(
                        Query.newBuilder().setWhere("{\"email\":\"alice@example.com\"}").build());
        User selected =
                users.findFirst(
                        Query.newBuilder()
                                .setWhere("{\"email\":\"alice@example.com\"}")
                                .addSelect("id")
                                .addSelect("password")
                                .build());
        User withoutHash =
                users.findFirst(
                        Query.newBuilder()
                                .setWhere("{\"email\":\"alice@example.com\"}")
                                .addSelect("name")
                                .build());

        assertThat(account.getPassword()).isEqualTo("$2b$10$hash-of-alice");
        assertThat(account.getName()).isEqualTo("alice");
        assertThat(account.getEmail()).isEqualTo("alice@example.com");
        assertThat(account.getVersion()).isZero();
        assertThat(selected.getPassword()).isEqualTo("$2b$10$hash-of-alice");
        assertThat(selected.hasName()).isFalse();
        assertThat(withoutHash.hasPassword()).isFalse();
        assertThat(withoutHash.getName()).isEqualTo("alice");
        assertThat(users.findUnique(Id.newBuilder().setId(account.getId()).build()).hasPassword())
                .isFalse();
        assertThat(users.findMany(Query.getDefaultInstance()).getEdgesList())
                .allSatisfy(edge -> assertThat(edge.getNode().hasPassword()).isFalse());
    }

    @Test
    void pagesForwardAndBackwardThroughOrderedResults() {
        FindUsersPayload first =
                users.findMany(
                        Query.newBuilder().setOrderBy("[{\"name\":\"desc\"}]").setTake(2).build());
        FindUsersPayload second =
                users.findMany(
                        Query.newBuilder()
                                .setOrderBy("[{\"name\":\"desc\"}]")
                                .setTake(2)
                                .setAfter(first.getPageInfo().getEndCursor())
                                .build());
        FindUsersPayload back =
                users.findMany(
                        Query.newBuilder()
                                .setOrderBy("[{\"name\":\"desc\"}]")
                                .setTake(2)
                                .setBefore(second.getPageInfo().getStartCursor())
                                .build());

        assertThat(names(first)).containsExactly("eve", "dave");
        assertThat(first.getPageInfo().getHasNextPage()).isTrue();
        assertThat(first.getPageInfo().getHasPreviousPage()).isFalse();
        assertThat(names(second)).containsExactly("carol", "bob");
        assertThat(names(back)).containsExactly("eve", "dave");
        assertThat(back.getPageInfo().getHasPreviousPage()).isFalse();
        assertThat(first.getEdges(0).getNode().hasPassword()).isFalse();
    }

    @Test
    void filtersAndCounts() {
        assertThat(
                        users.count(
                                        Query.newBuilder()
                                                .setWhere(
                                                        "{\"name\":{\"contains\":\"A\",\"mode\":\"insensitive\"}}")
                                                .build())
                                .getCount())
                .isEqualTo(3);
        assertThat(users.count(Query.getDefaultInstance()).getCount()).isEqualTo(5);
    }

    @Test
    void looksUsersUpByIdThroughTheCache() {
        List<String> ids =
                users.findMany(Query.getDefaultInstance()).getEdgesList().stream()
                        .map(edge -> edge.getNode().getId())
                        .toList();
        Query lookup =
                Query.newBuilder()
                        .setWhere(
                                "{\"id\":{\"in\":[\"" + ids.get(3) + "\",\"" + ids.get(1) + "\"]}}")
                        .build();

        FindUsersPayload found = users.findMany(lookup);

        assertThat(found.getEdgesList())
                .extracting(edge -> edge.getNode().getId())
                .containsExactly(ids.get(1), ids.get(3));
        assertThat(redis.hasKey("users-svc:user:v1:" + ids.get(1))).isTrue();
    }

    @Test
    void updatesTheFieldsTheMaskNamesAndClearsTheOnesItLeavesOut() {
        User alice = byEmail("alice@example.com");

        User renamed =
                users.update(
                        UpdateUserInput.newBuilder()
                                .setId(alice.getId())
                                .setData(User.newBuilder().setName("Alice"))
                                .build());
        User withoutAge =
                users.update(
                        UpdateUserInput.newBuilder()
                                .setId(alice.getId())
                                .setData(User.getDefaultInstance())
                                .setUpdateMask(FieldMask.newBuilder().addPaths("age"))
                                .build());

        assertThat(renamed.getName()).isEqualTo("Alice");
        assertThat(renamed.getAge()).isEqualTo(alice.getAge());
        assertThat(renamed.getVersion()).isEqualTo(1);
        assertThat(withoutAge.hasAge()).isFalse();
        assertThat(withoutAge.getName()).isEqualTo("Alice");
        assertThat(users.findUnique(Id.newBuilder().setId(alice.getId()).build()))
                .isEqualTo(withoutAge);
    }

    @Test
    void clearsEveryOptionalFieldTheMaskNames() {
        User carol = byEmail("carol@example.com");
        User changed =
                users.update(
                        UpdateUserInput.newBuilder()
                                .setId(carol.getId())
                                .setData(
                                        User.newBuilder()
                                                .setEmail("carol@example.org")
                                                .setPassword("$2b$10$new")
                                                .setAge(40))
                                .setUpdateMask(
                                        FieldMask.newBuilder()
                                                .addPaths("name")
                                                .addPaths("email")
                                                .addPaths("password")
                                                .addPaths("age"))
                                .build());

        User cleared =
                users.update(
                        UpdateUserInput.newBuilder()
                                .setId(carol.getId())
                                .setUpdateMask(
                                        FieldMask.newBuilder()
                                                .addPaths("email")
                                                .addPaths("password"))
                                .build());
        User selected =
                users.findFirst(
                        Query.newBuilder()
                                .setWhere("{\"id\":\"" + carol.getId() + "\"}")
                                .addSelect("password")
                                .build());

        assertThat(changed.hasName()).isFalse();
        assertThat(changed.getEmail()).isEqualTo("carol@example.org");
        assertThat(changed.getAge()).isEqualTo(40);
        assertThat(cleared.hasEmail()).isFalse();
        assertThat(selected.hasPassword()).isFalse();
        assertThat(selected.getId()).isEqualTo(carol.getId());
    }

    @Test
    void answersWithTheStatusOfEachMistake() {
        String missing = "0190a000-0000-7000-8000-000000000009";
        assertStatus(
                () -> users.findUnique(Id.newBuilder().setId(missing).build()),
                Status.Code.NOT_FOUND,
                "Record not found.");
        assertStatus(
                () ->
                        users.update(
                                UpdateUserInput.newBuilder()
                                        .setId(missing)
                                        .setData(User.newBuilder().setName("x"))
                                        .build()),
                Status.Code.NOT_FOUND,
                "Record not found.");
        assertStatus(
                () ->
                        users.create(
                                CreateUserInput.newBuilder()
                                        .setName("again")
                                        .setEmail("bob@example.com")
                                        .build()),
                Status.Code.ALREADY_EXISTS,
                "Record already exists.");
        assertStatus(
                () -> users.findMany(Query.newBuilder().setWhere("{\"nope\":1}").build()),
                Status.Code.INVALID_ARGUMENT,
                "Invalid query.");
        assertStatus(
                () -> users.findMany(Query.newBuilder().setWhere("not json").build()),
                Status.Code.INVALID_ARGUMENT,
                "The where argument is not valid JSON.");
        assertStatus(
                () -> users.deleteMany(Query.getDefaultInstance()),
                Status.Code.INVALID_ARGUMENT,
                "A where argument is required.");
        assertStatus(
                () ->
                        users.update(
                                UpdateUserInput.newBuilder()
                                        .setId(byEmail("bob@example.com").getId())
                                        .setUpdateMask(FieldMask.newBuilder().addPaths("createdAt"))
                                        .build()),
                Status.Code.INVALID_ARGUMENT,
                "Invalid data.");
        assertStatus(
                () -> users.findUnique(Id.newBuilder().setId("nope").build()),
                Status.Code.INVALID_ARGUMENT,
                "Invalid data.");
    }

    @Test
    void deletesUsers() {
        User bob = byEmail("bob@example.com");
        users.findUnique(Id.newBuilder().setId(bob.getId()).build());

        int deleted =
                users.deleteMany(
                                Query.newBuilder()
                                        .setWhere("{\"id\":\"" + bob.getId() + "\"}")
                                        .build())
                        .getCount();

        assertThat(deleted).isEqualTo(1);
        assertStatus(
                () -> users.findUnique(Id.newBuilder().setId(bob.getId()).build()),
                Status.Code.NOT_FOUND,
                "Record not found.");
    }

    @Test
    void feedsTheSearchIndexNamesButNeverEmails() {
        List<SearchChange> changes =
                SearchFeedServiceGrpc.newBlockingStub(channels.createChannel("users"))
                        .listChanges(ListChangesInput.getDefaultInstance())
                        .getChangesList();

        assertThat(changes).hasSize(5);
        assertThat(changes.getFirst().getDocument().getName()).isEqualTo("alice");
        assertThat(changes.getFirst().getDocument().toString()).doesNotContain("example.com");
    }

    @Test
    void reportsItsHealth() {
        HealthGrpc.HealthBlockingStub health =
                HealthGrpc.newBlockingStub(channels.createChannel("users"));

        assertThat(health.check(HealthCheckRequest.getDefaultInstance()).getStatus())
                .isEqualTo(ServingStatus.SERVING);
        assertThat(
                        health.check(
                                        HealthCheckRequest.newBuilder()
                                                .setService("user.UsersService")
                                                .build())
                                .getStatus())
                .isEqualTo(ServingStatus.SERVING);
        assertThat(
                        health.check(
                                        HealthCheckRequest.newBuilder()
                                                .setService("search.SearchFeedService")
                                                .build())
                                .getStatus())
                .isEqualTo(ServingStatus.SERVING);
        assertThat(
                        health.check(HealthCheckRequest.newBuilder().setService("liveness").build())
                                .getStatus())
                .isEqualTo(ServingStatus.SERVING);
    }

    private User byEmail(String email) {
        return users.findFirst(
                Query.newBuilder().setWhere("{\"email\":\"" + email + "\"}").build());
    }

    private static List<String> names(FindUsersPayload page) {
        return page.getEdgesList().stream().map(UserEdge::getNode).map(User::getName).toList();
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
