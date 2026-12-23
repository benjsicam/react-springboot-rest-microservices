package com.benjsicam.blog.data.store;

import com.benjsicam.blog.data.cache.EntityCache;
import com.benjsicam.blog.data.errors.ErrorMessages;
import com.benjsicam.blog.data.errors.RecordNotFoundException;
import com.benjsicam.blog.data.query.Connection;
import com.benjsicam.blog.data.query.EntityFields;
import com.benjsicam.blog.data.query.IdLookup;
import com.benjsicam.blog.data.query.InvalidQueryException;
import com.benjsicam.blog.data.query.QueryArguments;
import com.benjsicam.blog.data.query.RecordQueries;
import com.benjsicam.blog.data.query.WhereTranslator;
import com.google.protobuf.FieldMask;
import com.google.protobuf.Message;
import com.google.protobuf.util.FieldMaskUtil;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * The query and write operations of a service on the records of one entity, answered as protobuf
 * messages: findMany, findUnique, findFirst, count, create, update and deleteMany.
 *
 * <p>findUnique and the findMany calls that only look records up by id read through the {@link
 * EntityCache}; update and deleteMany uncache what they change, and do not happen when they cannot.
 * Every write commits before the cache is told it is done.
 *
 * @param <E> the JPA entity
 * @param <M> the protobuf message of a record
 */
public class RecordStore<E, M extends Message> {

    /** How many records deleteMany looks up, uncaches and deletes at a time. */
    public static final int DELETE_BATCH_SIZE = 1000;

    private final Class<E> entityClass;
    private final String cacheName;
    private final EntityManager entityManager;
    private final RecordQueries<E> queries;
    private final EntityCache cache;
    private final TransactionTemplate writes;
    private final TransactionTemplate reads;
    private final M prototype;
    private final RecordMapper<E, M> mapper;
    private final Function<M, String> idOf;

    /**
     * @param cacheName the name of the entity in cache keys ({@code post}, for instance)
     * @param prototype the default instance of the message, to read cached records with
     * @param idOf the id of a record's message
     */
    public RecordStore(
            Class<E> entityClass,
            String cacheName,
            EntityFields fields,
            Function<E, UUID> entityId,
            EntityManager entityManager,
            EntityCache cache,
            PlatformTransactionManager transactionManager,
            M prototype,
            RecordMapper<E, M> mapper,
            Function<M, String> idOf) {
        this.entityClass = entityClass;
        this.cacheName = cacheName;
        this.entityManager = entityManager;
        this.queries = new RecordQueries<>(entityManager, entityClass, fields, entityId);
        this.cache = cache;
        this.writes = new TransactionTemplate(transactionManager);
        this.reads = new TransactionTemplate(transactionManager);
        this.reads.setReadOnly(true);
        this.prototype = prototype;
        this.mapper = mapper;
        this.idOf = idOf;
    }

    /**
     * A page of records. A lookup by ids (see {@link IdLookup}) reads through the cache, and is in
     * id order.
     */
    public Connection<M> findMany(QueryArguments arguments) {
        Optional<List<String>> ids = IdLookup.idsOf(arguments);
        if (ids.isPresent()) {
            List<M> records =
                    new ArrayList<>(
                            cache.readMany(cacheName, ids.get(), prototype, this::load, idOf));
            records.sort(Comparator.comparing(idOf));
            return Connection.of(records, idOf, false, false);
        }
        Set<String> select = arguments.select();
        Connection<E> page = read(() -> queries.findPage(arguments));
        return page.map(record -> project(mapper.toMessage(record, select), select));
    }

    /** The record of this id, from the cache when it holds it. */
    public Optional<M> findUnique(String id) {
        UUID uuid = WhereTranslator.toUuid(id);
        return cache.read(
                cacheName,
                id,
                prototype,
                () ->
                        read(() -> Optional.ofNullable(entityManager.find(entityClass, uuid)))
                                .map(record -> mapper.toMessage(record, Set.of())),
                idOf);
    }

    /** The first record that matches, by id, with the selected fields. */
    public Optional<M> findFirst(QueryArguments arguments) {
        Set<String> select = queries.select(arguments.select());
        Set<String> selected = arguments.select().isEmpty() ? Set.of() : select;
        return read(() -> queries.findFirst(arguments.where()))
                .map(record -> project(mapper.toMessage(record, selected), selected));
    }

    public long count(@Nullable JsonNode where) {
        return read(() -> queries.count(where));
    }

    /** Creates the record. */
    public M create(E record) {
        return writes.execute(status -> {
            entityManager.persist(record);
            entityManager.flush();
            return mapper.toMessage(record, Set.of());
        });
    }

    /**
     * Changes the record of this id, and uncaches it. NOT_FOUND when it does not exist; ABORTED
     * when another update changed it in between.
     */
    public M update(String id, Consumer<E> change) {
        UUID uuid = WhereTranslator.toUuid(id);
        if (read(() -> entityManager.find(entityClass, uuid)) == null) {
            throw new RecordNotFoundException();
        }
        return cache.write(
                cacheName,
                List.of(id),
                () ->
                        writes.execute(status -> {
                            E record = entityManager.find(entityClass, uuid);
                            if (record == null) {
                                throw new RecordNotFoundException();
                            }
                            change.accept(record);
                            entityManager.flush();
                            return mapper.toMessage(record, Set.of());
                        }));
    }

    /**
     * Deletes the records that match, which a where argument must name: without one it would delete
     * every record. In batches, each looking its ids up first, to uncache exactly the records it
     * deletes; until a batch is not full.
     */
    public int deleteMany(@Nullable JsonNode where) {
        if (QueryArguments.isEmpty(where)) {
            throw new InvalidQueryException(ErrorMessages.WHERE_REQUIRED);
        }
        int deleted = 0;
        while (true) {
            List<UUID> ids = read(() -> queries.findIds(where, DELETE_BATCH_SIZE));
            if (ids.isEmpty()) {
                return deleted;
            }
            List<String> keys = ids.stream().map(UUID::toString).toList();
            Integer count =
                    cache.write(
                            cacheName,
                            keys,
                            () -> writes.execute(status -> queries.deleteMatching(where, ids)));
            deleted += count == null ? 0 : count;
            if (ids.size() < DELETE_BATCH_SIZE) {
                return deleted;
            }
        }
    }

    /**
     * Runs code that writes several records in one transaction, the caller uncaching them (see
     * {@link EntityCache}).
     */
    public <R> R inTransaction(Function<EntityManager, R> work) {
        return writes.execute(status -> work.apply(entityManager));
    }

    public EntityCache cache() {
        return cache;
    }

    public String cacheName() {
        return cacheName;
    }

    // The records of these ids that exist, from the database
    private List<M> load(List<String> ids) {
        List<UUID> uuids = ids.stream().map(WhereTranslator::toUuid).toList();
        return read(() ->
                        entityManager
                                .createQuery(
                                        "SELECT record FROM "
                                                + entityManager
                                                        .getMetamodel()
                                                        .entity(entityClass)
                                                        .getName()
                                                + " record WHERE record.id IN :ids",
                                        entityClass)
                                .setParameter("ids", uuids)
                                .getResultList())
                .stream()
                .map(record -> mapper.toMessage(record, Set.of()))
                .toList();
    }

    private <R> R read(Supplier<R> query) {
        return reads.execute(status -> query.get());
    }

    /** The message with only the selected fields and the id, or whole when none is selected. */
    @SuppressWarnings("unchecked")
    private M project(M message, Set<String> select) {
        if (select.isEmpty()) {
            return message;
        }
        FieldMask mask =
                FieldMask.newBuilder().addPaths(EntityFields.ID).addAllPaths(select).build();
        Message.Builder builder = message.newBuilderForType();
        // A field the record leaves unset stays unset, rather than taking its default value
        FieldMaskUtil.merge(
                mask,
                message,
                builder,
                new FieldMaskUtil.MergeOptions().setReplacePrimitiveFields(true));
        return (M) builder.build();
    }
}
