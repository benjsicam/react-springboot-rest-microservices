package com.benjsicam.blog.data.cache;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Message;
import com.google.protobuf.util.JsonFormat;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisStringCommands.SetOption;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.types.Expiration;

/**
 * A read-through cache of records by id, in Redis, shared by every replica of the service. Records
 * are kept as the JSON of their protobuf message, under {@code <service>:<entity>:v1:<id>}.
 *
 * <p>Reads fail open: when Redis is down or slow, they read the database. Writes that change or
 * delete cached records fail closed: they first mark the records in Redis ({@link #WRITE_GUARD})
 * and do not happen when they cannot, so that a record is never cached older than its last write,
 * whichever replica wrote it. While a record is marked, reads go to the database and do not cache
 * it.
 */
public class EntityCache {

    /**
     * How long, after a write starts and again once it ends, the written records are not cached
     * again: longer than a write or a read of the database can take (PgBouncer queues a query for
     * 30 seconds at most), so that a read that started before the write cannot cache what it read
     * once the write is done, even if the renewal after the write fails.
     */
    public static final Duration WRITE_GUARD = Duration.ofSeconds(60);

    // Marks a record that is being written. Never a cached record, which is a JSON object
    private static final String GUARD_VALUE = "";

    // Part of every key: a change to what is cached changes it, so that replicas of two versions
    // never read each other's records during a rollout
    private static final String KEY_VERSION = "v1";

    private static final Logger log = LoggerFactory.getLogger(EntityCache.class);

    private final StringRedisTemplate redis;
    private final String keyPrefix;
    private final Duration ttl;
    private final AtomicBoolean available = new AtomicBoolean(true);
    private final JsonFormat.Printer printer =
            JsonFormat.printer().omittingInsignificantWhitespace();
    private final JsonFormat.Parser parser = JsonFormat.parser().ignoringUnknownFields();

    /**
     * @param keyPrefix what every key starts with: the service's name, as the cache may be shared
     * @param ttl how long a record stays cached
     */
    public EntityCache(StringRedisTemplate redis, String keyPrefix, Duration ttl) {
        this.redis = redis;
        this.keyPrefix = keyPrefix;
        this.ttl = ttl;
    }

    /**
     * The cached record of the entity with this id, or else the one {@code load} reads, which is
     * then cached unless it is missing or being written.
     */
    public <M extends Message> Optional<M> read(
            String entity,
            String id,
            M prototype,
            Supplier<Optional<M>> load,
            Function<M, String> idOf) {
        List<M> records =
                readMany(
                        entity,
                        List.of(id),
                        prototype,
                        missing -> load.get().stream().toList(),
                        idOf);
        return records.stream().findFirst();
    }

    /**
     * The records of these ids: those the cache holds, and the others from one call to {@code
     * load}, which are then cached unless they are being written. Records that do not exist are
     * left out. In no particular order.
     */
    public <M extends Message> List<M> readMany(
            String entity,
            Collection<String> ids,
            M prototype,
            Function<List<String>, List<M>> load,
            Function<M, String> idOf) {
        List<String> distinct = new ArrayList<>(new LinkedHashSet<>(ids));
        if (distinct.isEmpty()) {
            return List.of();
        }
        List<String> values = get(distinct.stream().map(id -> key(entity, id)).toList());
        if (values == null) {
            return load.apply(distinct);
        }

        List<M> records = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        Set<String> fillable = new HashSet<>();
        for (int index = 0; index < distinct.size(); index++) {
            String id = distinct.get(index);
            String value = values.get(index);
            M cached = value == null || value.isEmpty() ? null : parse(value, prototype);
            if (cached != null) {
                records.add(cached);
            } else {
                missing.add(id);
                // Only after a miss: not while a record is being written
                if (value == null) {
                    fillable.add(id);
                }
            }
        }
        if (!missing.isEmpty()) {
            List<M> loaded = load.apply(missing);
            records.addAll(loaded);
            fill(
                    entity,
                    loaded.stream()
                            .filter(record -> fillable.contains(idOf.apply(record)))
                            .toList(),
                    idOf);
        }
        return records;
    }

    /**
     * Runs a write that changes or deletes the records of these ids, and uncaches them. The write
     * does not run if they cannot be uncached: {@link CacheUnavailableException}. The write should
     * commit before it returns, so that the second guard covers the reads that started during it.
     */
    public <R> R write(String entity, Collection<String> ids, Supplier<R> write) {
        if (ids.isEmpty()) {
            return write.get();
        }
        guard(entity, ids);
        try {
            return write.get();
        } finally {
            // Again, in case the write took long: a read that started during the write must not
            // cache what it read
            try {
                guard(entity, ids);
            } catch (CacheUnavailableException error) {
                log.atWarn()
                        .setCause(error.getCause())
                        .addKeyValue("entity", entity)
                        .log("Cache write guard not renewed");
            }
        }
    }

    private String key(String entity, String id) {
        return keyPrefix + ":" + entity + ":" + KEY_VERSION + ":" + id;
    }

    // The cached values (null when there is none), or null when Redis cannot be reached
    private List<String> get(List<String> keys) {
        try {
            List<String> values = redis.opsForValue().multiGet(keys);
            if (values == null || values.size() != keys.size()) {
                return null;
            }
            markAvailable();
            return values;
        } catch (DataAccessException error) {
            markUnavailable(error);
            return null;
        }
    }

    private <M extends Message> void fill(
            String entity, List<M> records, Function<M, String> idOf) {
        if (records.isEmpty()) {
            return;
        }
        try {
            redis.executePipelined(
                    (RedisCallback<Object>)
                            connection -> {
                                // NX: a write that started since the miss has
                                // marked the key, and wins
                                for (M record : records) {
                                    connection
                                            .stringCommands()
                                            .set(
                                                    bytes(key(entity, idOf.apply(record))),
                                                    bytes(print(record)),
                                                    Expiration.from(ttl),
                                                    SetOption.ifAbsent());
                                }
                                return null;
                            });
        } catch (DataAccessException error) {
            log.atWarn().setCause(error).log("Cache fill failed");
        }
    }

    private void guard(String entity, Collection<String> ids) {
        try {
            redis.executePipelined(
                    (RedisCallback<Object>)
                            connection -> {
                                for (String id : new LinkedHashSet<>(ids)) {
                                    connection
                                            .stringCommands()
                                            .set(
                                                    bytes(key(entity, id)),
                                                    bytes(GUARD_VALUE),
                                                    Expiration.from(WRITE_GUARD),
                                                    SetOption.upsert());
                                }
                                return null;
                            });
            markAvailable();
        } catch (DataAccessException error) {
            markUnavailable(error);
            throw new CacheUnavailableException(error);
        }
    }

    // One line when the cache goes away and one when it is back,
    // rather than one for each failed command
    private void markUnavailable(Exception error) {
        if (available.compareAndSet(true, false)) {
            log.atWarn().setCause(error).log("Cache unavailable: reading from the database");
        }
    }

    private void markAvailable() {
        if (available.compareAndSet(false, true)) {
            log.info("Cache available again");
        }
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private String print(Message record) {
        try {
            return printer.print(record);
        } catch (InvalidProtocolBufferException error) {
            throw new IllegalStateException("A record cannot be written as JSON", error);
        }
    }

    // A record written by another version, which does not parse, is a miss
    @SuppressWarnings("unchecked")
    private <M extends Message> M parse(String json, M prototype) {
        try {
            Message.Builder builder = prototype.newBuilderForType();
            parser.merge(json, builder);
            return (M) builder.build();
        } catch (InvalidProtocolBufferException error) {
            return null;
        }
    }
}
