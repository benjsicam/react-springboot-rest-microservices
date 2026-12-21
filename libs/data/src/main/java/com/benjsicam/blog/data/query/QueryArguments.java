package com.benjsicam.blog.data.query;

import com.benjsicam.blog.data.errors.ErrorMessages;
import com.benjsicam.blog.proto.commons.Query;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The arguments of a query, from the {@code commons.Query} message: the fields to select, the where
 * and orderBy arguments (JSON-encoded Prisma inputs, which the gateway passes through), the page
 * size and the cursor to page after or before. Their shape is checked here; {@link WhereTranslator}
 * and {@link RecordQueries} check the fields and filters.
 *
 * @param select the fields to answer with, all of them when empty
 * @param where the filter, null for none
 * @param orderBy the sort, empty for none
 * @param take the page size, 0 for the default
 * @param before the cursor to page before, null for none
 * @param after the cursor to page after, null for none
 */
public record QueryArguments(
        Set<String> select,
        @Nullable JsonNode where,
        List<SortField> orderBy,
        int take,
        @Nullable String before,
        @Nullable String after) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public QueryArguments {
        select = Set.copyOf(select);
        orderBy = List.copyOf(orderBy);
    }

    /** The arguments of a query that only filters. */
    public static QueryArguments where(@Nullable JsonNode where) {
        return new QueryArguments(Set.of(), where, List.of(), 0, null, null);
    }

    /** The arguments of the query message, leaving out the empty ones. */
    public static QueryArguments from(Query query) {
        return new QueryArguments(
                new LinkedHashSet<>(query.getSelectList()),
                parseWhere(query.getWhere()),
                parseOrderBy(query.getOrderBy()),
                query.getTake(),
                emptyToNull(query.getBefore()),
                emptyToNull(query.getAfter()));
    }

    /** Parses a JSON-encoded Prisma where input: an object, or null when empty. */
    public static @Nullable JsonNode parseWhere(@Nullable String json) {
        JsonNode where = parse("where", json);
        if (where == null) {
            return null;
        }
        if (!where.isObject()) {
            throw new InvalidQueryException(ErrorMessages.INVALID_WHERE);
        }
        return where;
    }

    /**
     * Parses a JSON-encoded Prisma orderBy input: one {@code {field: "asc" | "desc"}} object or a
     * list of them.
     */
    public static List<SortField> parseOrderBy(@Nullable String json) {
        JsonNode orderBy = parse("orderBy", json);
        if (orderBy == null) {
            return List.of();
        }
        List<JsonNode> objects = new ArrayList<>();
        if (orderBy.isArray()) {
            orderBy.values().forEach(objects::add);
        } else {
            objects.add(orderBy);
        }

        List<SortField> fields = new ArrayList<>();
        for (JsonNode object : objects) {
            if (!object.isObject()) {
                throw new InvalidQueryException(ErrorMessages.INVALID_ORDER_BY);
            }
            for (Map.Entry<String, JsonNode> entry : object.properties()) {
                fields.add(new SortField(entry.getKey(), isAscending(entry.getValue())));
            }
        }
        return fields;
    }

    /**
     * Whether the where argument is missing or empty: deleteMany refuses it, which would delete
     * every record.
     */
    public static boolean isEmpty(@Nullable JsonNode where) {
        return where == null || where.isNull() || where.isEmpty();
    }

    private static boolean isAscending(JsonNode direction) {
        if (direction.isString()) {
            if ("asc".equals(direction.stringValue())) {
                return true;
            }
            if ("desc".equals(direction.stringValue())) {
                return false;
            }
        }
        throw new InvalidQueryException(ErrorMessages.INVALID_QUERY);
    }

    private static @Nullable JsonNode parse(String argument, @Nullable String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            return JSON.readTree(json);
        } catch (JacksonException error) {
            throw new InvalidQueryException(ErrorMessages.invalidJson(argument));
        }
    }

    private static @Nullable String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
