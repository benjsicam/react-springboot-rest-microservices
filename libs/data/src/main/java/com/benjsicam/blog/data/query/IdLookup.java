package com.benjsicam.blog.data.query;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Tells apart the findMany calls that only look records up by id, as the gateway's embedding of
 * related records does: the where argument is exactly {@code {"id": {"in": [...]}}}, without
 * select, orderBy or cursor, and the page holds every id. Such a call can be answered from the
 * cache.
 */
public final class IdLookup {

    private IdLookup() {}

    /** The ids such a call looks up, without duplicates, or empty for any other call. */
    public static Optional<List<String>> idsOf(QueryArguments arguments) {
        if (!arguments.select().isEmpty()
                || !arguments.orderBy().isEmpty()
                || arguments.before() != null
                || arguments.after() != null) {
            return Optional.empty();
        }
        JsonNode where = arguments.where();
        if (!hasOnlyKey(where, EntityFields.ID) || !hasOnlyKey(where.get(EntityFields.ID), "in")) {
            return Optional.empty();
        }
        JsonNode list = where.get(EntityFields.ID).get("in");
        if (!list.isArray()) {
            return Optional.empty();
        }
        Set<String> ids = new LinkedHashSet<>();
        for (JsonNode id : list.values()) {
            if (!id.isString()) {
                return Optional.empty();
            }
            ids.add(id.stringValue());
        }
        int pageSize = arguments.take() > 0 ? arguments.take() : RecordQueries.DEFAULT_PAGE_SIZE;
        return ids.size() <= pageSize ? Optional.of(new ArrayList<>(ids)) : Optional.empty();
    }

    private static boolean hasOnlyKey(JsonNode node, String key) {
        return node != null && node.isObject() && node.size() == 1 && node.has(key);
    }
}
