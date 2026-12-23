package com.benjsicam.blog.data.query;

import com.benjsicam.blog.data.errors.ErrorMessages;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaDelete;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Selection;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * Prisma-style queries on the records of one entity: findMany as Relay-style cursor pages,
 * findFirst, count, and the lookups deleteMany needs, with where and orderBy arguments as Prisma
 * takes them (see {@link WhereTranslator}).
 *
 * <p>Pages are sorted by the requested fields and then by id, so that the order is stable and a
 * cursor (the id of a record) is unique. Paging after a cursor takes the records that sort after
 * the cursor's record (keyset pagination, null-aware: PostgreSQL sorts nulls last going up and
 * first going down); paging before it takes the records that sort after it in the reverse order,
 * and turns them back. One extra record tells whether another page exists in the direction of
 * travel. A cursor whose record no longer exists gives an empty page, as in Prisma.
 */
public class RecordQueries<T> {

    /** The page size when a query does not set one. */
    public static final int DEFAULT_PAGE_SIZE = 25;

    private final EntityManager entityManager;
    private final Class<T> entityClass;
    private final EntityFields fields;
    private final WhereTranslator translator;
    private final Function<T, UUID> idOf;

    public RecordQueries(
            EntityManager entityManager,
            Class<T> entityClass,
            EntityFields fields,
            Function<T, UUID> idOf) {
        this.entityManager = entityManager;
        this.entityClass = entityClass;
        this.fields = fields;
        this.translator = new WhereTranslator(fields);
        this.idOf = idOf;
    }

    public EntityFields fields() {
        return fields;
    }

    /** The fields to answer with: these, checked, and the id, or every field when none is named. */
    public Set<String> select(Set<String> select) {
        if (select.isEmpty()) {
            return fields.names();
        }
        for (String field : select) {
            fields.typeOf(field);
        }
        return select;
    }

    /** A page of the records that match the arguments. */
    public Connection<T> findPage(QueryArguments arguments) {
        select(arguments.select());
        int take = arguments.take() > 0 ? arguments.take() : DEFAULT_PAGE_SIZE;
        List<SortField> order = withIdLast(arguments.orderBy());
        Function<T, String> cursorId = record -> idOf.apply(record).toString();

        if (arguments.after() != null) {
            Optional<Tuple> cursor = cursorValues(arguments.after(), order);
            if (cursor.isEmpty()) {
                return Connection.of(List.of(), cursorId, false, true);
            }
            List<T> records = find(arguments.where(), order, cursor.get(), take + 1);
            boolean hasNextPage = records.size() > take;
            return Connection.of(first(records, take), cursorId, hasNextPage, true);
        }

        if (arguments.before() != null) {
            List<SortField> reversed = order.stream().map(SortField::reversed).toList();
            Optional<Tuple> cursor = cursorValues(arguments.before(), reversed);
            if (cursor.isEmpty()) {
                return Connection.of(List.of(), cursorId, true, false);
            }
            List<T> records =
                    new ArrayList<>(find(arguments.where(), reversed, cursor.get(), take + 1));
            boolean hasPreviousPage = records.size() > take;
            List<T> page = new ArrayList<>(first(records, take));
            Collections.reverse(page);
            return Connection.of(page, cursorId, true, hasPreviousPage);
        }

        List<T> records = find(arguments.where(), order, null, take + 1);
        return Connection.of(first(records, take), cursorId, records.size() > take, false);
    }

    /** The first record that matches, by id. */
    public Optional<T> findFirst(@Nullable JsonNode where) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<T> query = cb.createQuery(entityClass);
        Root<T> root = query.from(entityClass);
        query.where(translator.toPredicate(where, root, cb))
                .orderBy(cb.asc(root.get(EntityFields.ID)));
        return entityManager.createQuery(query).setMaxResults(1).getResultList().stream()
                .findFirst();
    }

    /** How many records match. */
    public long count(@Nullable JsonNode where) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Long> query = cb.createQuery(Long.class);
        Root<T> root = query.from(entityClass);
        query.select(cb.count(root)).where(translator.toPredicate(where, root, cb));
        return entityManager.createQuery(query).getSingleResult();
    }

    /** The ids of at most {@code limit} records that match. */
    public List<UUID> findIds(@Nullable JsonNode where, int limit) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<UUID> query = cb.createQuery(UUID.class);
        Root<T> root = query.from(entityClass);
        query.select(root.get(EntityFields.ID)).where(translator.toPredicate(where, root, cb));
        return entityManager.createQuery(query).setMaxResults(limit).getResultList();
    }

    /**
     * Deletes the records of these ids that still match: in a transaction. Returns how many it
     * deleted.
     */
    public int deleteMatching(@Nullable JsonNode where, Collection<UUID> ids) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaDelete<T> delete = cb.createCriteriaDelete(entityClass);
        Root<T> root = delete.from(entityClass);
        delete.where(translator.toPredicate(where, root, cb), root.get(EntityFields.ID).in(ids));
        return entityManager.createQuery(delete).executeUpdate();
    }

    private List<T> find(
            @Nullable JsonNode where, List<SortField> order, @Nullable Tuple cursor, int limit) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<T> query = cb.createQuery(entityClass);
        Root<T> root = query.from(entityClass);
        Predicate filter = translator.toPredicate(where, root, cb);
        if (cursor != null) {
            filter = cb.and(filter, after(cb, root, order, cursor));
        }
        List<Order> orders = new ArrayList<>();
        for (SortField field : order) {
            Path<Object> path = root.get(field.field());
            orders.add(field.ascending() ? cb.asc(path) : cb.desc(path));
        }
        query.where(filter).orderBy(orders);
        return entityManager.createQuery(query).setMaxResults(limit).getResultList();
    }

    /** The values of the sort fields of the cursor's record, if it exists. */
    private Optional<Tuple> cursorValues(String cursor, List<SortField> order) {
        UUID id = toCursorId(cursor);
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Tuple> query = cb.createTupleQuery();
        Root<T> root = query.from(entityClass);
        List<Selection<?>> selections = new ArrayList<>();
        for (SortField field : order) {
            selections.add(root.get(field.field()));
        }
        query.multiselect(selections).where(cb.equal(root.get(EntityFields.ID), id));
        return entityManager.createQuery(query).getResultList().stream().findFirst();
    }

    /**
     * The records that sort after the cursor's: equal on the first fields and beyond it on the next
     * one.
     */
    private Predicate after(CriteriaBuilder cb, Root<T> root, List<SortField> order, Tuple cursor) {
        List<Predicate> alternatives = new ArrayList<>();
        for (int index = 0; index < order.size(); index++) {
            List<Predicate> terms = new ArrayList<>();
            for (int previous = 0; previous < index; previous++) {
                terms.add(same(cb, root.get(order.get(previous).field()), cursor.get(previous)));
            }
            terms.add(
                    beyond(
                            cb,
                            root.get(order.get(index).field()),
                            order.get(index).ascending(),
                            cursor.get(index)));
            alternatives.add(cb.and(terms.toArray(new Predicate[0])));
        }
        return cb.or(alternatives.toArray(new Predicate[0]));
    }

    private static Predicate same(CriteriaBuilder cb, Path<Object> path, @Nullable Object value) {
        return value == null ? cb.isNull(path) : cb.equal(path, value);
    }

    // The sort fields are comparable: strings, numbers, booleans, UUIDs and timestamps
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Predicate beyond(
            CriteriaBuilder cb, Path<Object> path, boolean ascending, @Nullable Object value) {
        Expression<Comparable> field = (Expression) path;
        if (ascending) {
            // Nulls come last: after a value come the greater values, then the nulls; nothing comes
            // after a null
            return value == null
                    ? cb.disjunction()
                    : cb.or(cb.greaterThan(field, (Comparable) value), cb.isNull(path));
        }
        // Nulls come first: after a null come all the values; after a value, the smaller ones
        return value == null ? cb.isNotNull(path) : cb.lessThan(field, (Comparable) value);
    }

    private List<SortField> withIdLast(List<SortField> orderBy) {
        List<SortField> order = new ArrayList<>();
        boolean hasId = false;
        for (SortField field : orderBy) {
            fields.typeOf(field.field());
            order.add(field);
            hasId = hasId || EntityFields.ID.equals(field.field());
        }
        if (!hasId) {
            order.add(SortField.asc(EntityFields.ID));
        }
        return order;
    }

    private static UUID toCursorId(String cursor) {
        String id = Cursors.decode(cursor);
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException error) {
            throw new InvalidQueryException(ErrorMessages.INVALID_CURSOR);
        }
    }

    private static <R> List<R> first(List<R> records, int count) {
        return records.size() > count ? records.subList(0, count) : records;
    }
}
