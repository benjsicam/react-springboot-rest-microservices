package com.benjsicam.blog.data.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.proto.post.Post;
import com.redis.testcontainers.RedisContainer;
import io.lettuce.core.ClientOptions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

class EntityCacheIT {

    private static final RedisContainer REDIS = new RedisContainer("redis:8.12-alpine");
    private static LettuceConnectionFactory connections;
    private static LettuceConnectionFactory deadConnections;

    private final Map<String, Post> database = new ConcurrentHashMap<>();
    private final List<List<String>> loads = new ArrayList<>();
    private StringRedisTemplate redis;
    private EntityCache cache;

    @BeforeAll
    static void startRedis() {
        REDIS.start();
        connections = factory(REDIS.getHost(), REDIS.getFirstMappedPort());
        // Nothing listens there: the cache is down
        deadConnections = factory("localhost", 1);
    }

    @AfterAll
    static void stopRedis() {
        connections.destroy();
        deadConnections.destroy();
        REDIS.stop();
    }

    @BeforeEach
    void setUp() {
        redis = new StringRedisTemplate(connections);
        redis.afterPropertiesSet();
        redis.execute(
                connection -> {
                    connection.serverCommands().flushAll();
                    return null;
                },
                true);
        cache = new EntityCache(redis, "posts-svc", Duration.ofMinutes(5));
        database.put("a", post("a", "Alpha"));
        database.put("b", post("b", "Beta"));
    }

    @Test
    void readsThroughAndThenFromTheCache() {
        assertThat(readMany("a", "b", "missing"))
                .extracting(Post::getTitle)
                .containsExactlyInAnyOrder("Alpha", "Beta");
        assertThat(readMany("a", "b"))
                .extracting(Post::getTitle)
                .containsExactlyInAnyOrder("Alpha", "Beta");

        assertThat(loads).containsExactly(List.of("a", "b", "missing"));
        assertThat(redis.opsForValue().get("posts-svc:post:v1:a")).contains("\"title\":\"Alpha\"");
        assertThat(redis.getExpire("posts-svc:post:v1:a")).isBetween(250L, 300L);
    }

    @Test
    void readsOneRecord() {
        Optional<Post> found =
                cache.read(
                        "post",
                        "a",
                        Post.getDefaultInstance(),
                        () -> Optional.ofNullable(database.get("a")),
                        Post::getId);
        Optional<Post> missing =
                cache.read(
                        "post",
                        "nope",
                        Post.getDefaultInstance(),
                        () -> Optional.ofNullable(database.get("nope")),
                        Post::getId);

        assertThat(found).map(Post::getTitle).contains("Alpha");
        assertThat(missing).isEmpty();
        assertThat(
                        cache.readMany(
                                "post",
                                List.of(),
                                Post.getDefaultInstance(),
                                ids -> List.of(),
                                Post::getId))
                .isEmpty();
    }

    @Test
    void uncachesWhatAWriteChangesAndDoesNotCacheItWhileItIsBeingWritten() {
        readMany("a");

        String result =
                cache.write(
                        "post",
                        List.of("a"),
                        () -> {
                            database.put("a", post("a", "Alpha 2"));
                            // A read during the write goes to the database and
                            // does not cache what it read
                            assertThat(readMany("a"))
                                    .extracting(Post::getTitle)
                                    .containsExactly("Alpha 2");
                            return "written";
                        });

        assertThat(result).isEqualTo("written");
        assertThat(redis.opsForValue().get("posts-svc:post:v1:a")).isEmpty();
        assertThat(redis.getExpire("posts-svc:post:v1:a")).isBetween(50L, 60L);
        assertThat(readMany("a")).extracting(Post::getTitle).containsExactly("Alpha 2");
        assertThat(cache.write("post", List.of(), () -> "nothing to uncache"))
                .isEqualTo("nothing to uncache");
    }

    @Test
    void readsTheDatabaseWhenTheCacheIsDown() {
        StringRedisTemplate dead = new StringRedisTemplate(deadConnections);
        dead.afterPropertiesSet();
        EntityCache down = new EntityCache(dead, "posts-svc", Duration.ofMinutes(5));

        List<Post> records =
                down.readMany(
                        "post",
                        List.of("a", "b"),
                        Post.getDefaultInstance(),
                        this::load,
                        Post::getId);

        assertThat(records).extracting(Post::getTitle).containsExactlyInAnyOrder("Alpha", "Beta");
    }

    @Test
    void refusesWritesWhenTheCacheIsDown() {
        StringRedisTemplate dead = new StringRedisTemplate(deadConnections);
        dead.afterPropertiesSet();
        EntityCache down = new EntityCache(dead, "posts-svc", Duration.ofMinutes(5));
        List<String> writes = new ArrayList<>();

        assertThatThrownBy(() -> down.write("post", List.of("a"), () -> writes.add("written")))
                .isInstanceOf(CacheUnavailableException.class)
                .hasMessage("The cache is unavailable.");
        assertThat(writes).isEmpty();
    }

    @Test
    void treatsARecordItCannotReadAsAMiss() {
        redis.opsForValue().set("posts-svc:post:v1:a", "{not json");

        assertThat(readMany("a")).extracting(Post::getTitle).containsExactly("Alpha");
    }

    private List<Post> readMany(String... ids) {
        return cache.readMany(
                "post", List.of(ids), Post.getDefaultInstance(), this::load, Post::getId);
    }

    private List<Post> load(List<String> ids) {
        loads.add(List.copyOf(ids));
        return ids.stream().map(database::get).filter(java.util.Objects::nonNull).toList();
    }

    private static Post post(String id, String title) {
        return Post.newBuilder().setId(id).setTitle(title).build();
    }

    private static LettuceConnectionFactory factory(String host, int port) {
        LettuceClientConfiguration client =
                LettuceClientConfiguration.builder()
                        .commandTimeout(Duration.ofMillis(500))
                        .clientOptions(
                                ClientOptions.builder()
                                        .disconnectedBehavior(
                                                ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                                        .build())
                        .build();
        LettuceConnectionFactory factory =
                new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port), client);
        factory.afterPropertiesSet();
        factory.start();
        return factory;
    }
}
