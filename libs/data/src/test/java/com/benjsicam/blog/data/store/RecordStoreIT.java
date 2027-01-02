package com.benjsicam.blog.data.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.data.PostgresContainers;
import com.benjsicam.blog.data.cache.EntityCache;
import com.benjsicam.blog.data.errors.InvalidDataException;
import com.benjsicam.blog.data.errors.RecordNotFoundException;
import com.benjsicam.blog.data.jpa.Note;
import com.benjsicam.blog.data.jpa.Timestamps;
import com.benjsicam.blog.data.query.Connection;
import com.benjsicam.blog.data.query.Edge;
import com.benjsicam.blog.data.query.InvalidQueryException;
import com.benjsicam.blog.data.query.QueryArguments;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.post.Post;
import com.redis.testcontainers.RedisContainer;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(RecordStoreIT.Containers.class)
class RecordStoreIT {

    private static final RedisContainer REDIS = new RedisContainer("redis:8.12-alpine");
    private static LettuceConnectionFactory connections;

    @TestConfiguration(proxyBeanMethods = false)
    static class Containers {
        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return PostgresContainers.POSTGRES;
        }
    }

    @Autowired private EntityManager entityManager;

    @Autowired private PlatformTransactionManager transactionManager;

    @Autowired private JdbcClient jdbc;

    private StringRedisTemplate redis;
    private RecordStore<Note, Post> store;

    @BeforeAll
    static void startRedis() {
        REDIS.start();
        connections =
                new LettuceConnectionFactory(
                        new RedisStandaloneConfiguration(
                                REDIS.getHost(), REDIS.getFirstMappedPort()));
        connections.afterPropertiesSet();
        connections.start();
    }

    @AfterAll
    static void stopRedis() {
        connections.destroy();
        REDIS.stop();
    }

    /**
     * Its writes commit, unlike those of the other test classes that share the database, which
     * expect no notes or queued changes: it takes them back after each test.
     */
    @AfterEach
    void deleteNotes() {
        jdbc.sql("DELETE FROM notes").update();
        jdbc.sql("DELETE FROM search_outbox").update();
    }

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM notes").update();
        redis = new StringRedisTemplate(connections);
        redis.afterPropertiesSet();
        EntityCache cache = new EntityCache(redis, "notes-svc", Duration.ofMinutes(5));
        store =
                new RecordStore<>(
                        Note.class,
                        "note",
                        Note.FIELDS,
                        Note::getId,
                        entityManager,
                        cache,
                        transactionManager,
                        Post.getDefaultInstance(),
                        RecordStoreIT::toPost,
                        Post::getId);
    }

    @Test
    void createsFindsAndCounts() {
        Post created = store.create(new Note("Hello", "World", 1, true, null));

        assertThat(created.getId()).isNotEmpty();
        assertThat(created.getVersion()).isZero();
        assertThat(created.getCreatedAt()).endsWith("Z").hasSize(24);
        assertThat(store.findUnique(created.getId())).contains(created);
        assertThat(redis.opsForValue().get("notes-svc:note:v1:" + created.getId()))
                .contains("Hello");
        assertThat(store.findUnique("0190a000-0000-7000-8000-000000000009")).isEmpty();
        assertThat(store.count(QueryArguments.parseWhere("{\"title\":\"Hello\"}"))).isEqualTo(1);
        assertThatThrownBy(() -> store.findUnique("nope")).isInstanceOf(InvalidDataException.class);
    }

    @Test
    void answersWithTheSelectedFieldsAndTheId() {
        Post created = store.create(new Note("Hello", "World", 1, true, null));
        QueryArguments selectTitle =
                QueryArguments.from(
                        Query.newBuilder()
                                .addSelect("title")
                                .setWhere("{\"title\":\"Hello\"}")
                                .build());

        Post first = store.findFirst(selectTitle).orElseThrow();
        Post page = store.findMany(selectTitle).edges().getFirst().node();

        assertThat(first)
                .isEqualTo(Post.newBuilder().setId(created.getId()).setTitle("Hello").build());
        assertThat(page).isEqualTo(first);
        assertThat(
                        store.findFirst(
                                QueryArguments.from(
                                        Query.newBuilder().setWhere("{\"title\":\"x\"}").build())))
                .isEmpty();
        assertThat(store.findFirst(QueryArguments.from(Query.getDefaultInstance())))
                .map(Post::getBody)
                .contains("World");
    }

    @Test
    void looksRecordsUpByIdThroughTheCacheInIdOrder() {
        List<String> ids = new ArrayList<>();
        for (String title : List.of("C", "A", "B")) {
            ids.add(store.create(new Note(title, null, null, null, null)).getId());
        }
        QueryArguments lookup =
                QueryArguments.from(
                        Query.newBuilder()
                                .setWhere(
                                        "{\"id\":{\"in\":[\""
                                                + ids.get(2)
                                                + "\",\""
                                                + ids.get(0)
                                                + "\",\""
                                                + ids.get(1)
                                                + "\"]}}")
                                .build());

        Connection<Post> first = store.findMany(lookup);
        Connection<Post> second = store.findMany(lookup);

        assertThat(first.edges()).extracting(Edge::node).extracting(Post::getId).isSorted();
        assertThat(second).isEqualTo(first);
        assertThat(first.pageInfo().hasNextPage()).isFalse();
    }

    @Test
    void updatesAndUncaches() {
        Post created = store.create(new Note("Before", null, null, null, null));
        store.findUnique(created.getId());

        Post updated = store.update(created.getId(), note -> note.setTitle("After"));

        assertThat(updated.getTitle()).isEqualTo("After");
        assertThat(updated.getVersion()).isEqualTo(1);
        assertThat(updated.getUpdatedAt()).isGreaterThanOrEqualTo(created.getUpdatedAt());
        assertThat(store.findUnique(created.getId())).map(Post::getTitle).contains("After");
        assertThatThrownBy(() -> store.update("0190a000-0000-7000-8000-000000000009", note -> {}))
                .isInstanceOf(RecordNotFoundException.class);
    }

    @Test
    void deletesInBatchesAndRequiresAFilter() {
        for (int index = 0; index < 3; index++) {
            store.create(new Note("Note " + index, null, index, null, null));
        }

        assertThat(store.deleteMany(QueryArguments.parseWhere("{\"rank\":{\"gte\":1}}")))
                .isEqualTo(2);
        assertThat(store.deleteMany(QueryArguments.parseWhere("{\"rank\":{\"gte\":1}}"))).isZero();
        assertThat(store.count(null)).isEqualTo(1);
        assertThatThrownBy(() -> store.deleteMany(null))
                .isInstanceOf(InvalidQueryException.class)
                .hasMessage("A where argument is required.");
        assertThatThrownBy(() -> store.deleteMany(QueryArguments.parseWhere("{}")))
                .isInstanceOf(InvalidQueryException.class);
        Long remaining =
                store.inTransaction(manager ->
                        manager.createQuery("SELECT count(n) FROM Note n", Long.class)
                                .getSingleResult());
        assertThat(remaining).isEqualTo(1L);
        assertThat(store.cacheName()).isEqualTo("note");
        assertThat(store.cache()).isNotNull();
    }

    private static Post toPost(Note note, Set<String> select) {
        Post.Builder post =
                Post.newBuilder()
                        .setId(note.getId().toString())
                        .setTitle(note.getTitle())
                        .setCreatedAt(Timestamps.format(note.getCreatedAt()))
                        .setUpdatedAt(Timestamps.format(note.getUpdatedAt()))
                        .setVersion(note.getVersion());
        if (note.getBody() != null) {
            post.setBody(note.getBody());
        }
        if (note.getPublished() != null) {
            post.setPublished(note.getPublished());
        }
        return post.build();
    }
}
