package com.benjsicam.blog.gateway.query;

import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.http.ErrorMessages;
import com.benjsicam.blog.proto.commons.Query;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Builds the queries of the lists and counts that the microservices answer (see commons.proto's
 * Query): the filters of the request, its search and its order, with the API's field names mapped
 * to the services' own (such as {@code authorId} to {@code author}), and its page.
 */
public final class ListQueries {

    /** The largest page of a list, and so the most records a page loads. */
    public static final int MAX_PAGE_SIZE = 100;

    private static final List<String> COMBINATORS = List.of("AND", "OR", "NOT");

    private ListQueries() {}

    /**
     * The page arguments of a list: forward with first and after, or backward with last and before.
     */
    public record Page(Integer first, Integer last, String before, String after) {}

    /** A search of a text field, case-insensitive; {@code null} for no search. */
    public static ObjectNode search(String field, String q) {
        if (!StringUtils.hasLength(q)) {
            return null;
        }
        ObjectNode filter = Json.object();
        filter.put("contains", q);
        filter.put("mode", "insensitive");
        ObjectNode where = Json.object();
        where.set(field, filter);
        return where;
    }

    /** The filters that are set, combined with AND, as JSON; empty for no filter. */
    public static String where(JsonNode... filters) {
        List<JsonNode> parts = new ArrayList<>();
        for (JsonNode filter : filters) {
            if (filter != null && !filter.isEmpty()) {
                parts.add(filter);
            }
        }
        if (parts.isEmpty()) {
            return "";
        }
        if (parts.size() == 1) {
            return Json.write(parts.get(0));
        }
        ObjectNode and = Json.object();
        ArrayNode list = and.putArray("AND");
        parts.forEach(list::add);
        return Json.write(and);
    }

    /** A filter whose fields are renamed, within AND, OR and NOT too; {@code null} for none. */
    public static JsonNode renameWhere(JsonNode where, Map<String, String> names) {
        if (where == null || names.isEmpty()) {
            return where;
        }
        if (where.isArray()) {
            ArrayNode renamed = JsonNodeFactory.instance.arrayNode();
            where.forEach(item -> renamed.add(renameWhere(item, names)));
            return renamed;
        }
        if (!where.isObject()) {
            return where;
        }
        ObjectNode renamed = Json.object();
        for (Map.Entry<String, JsonNode> field : where.properties()) {
            String name = field.getKey();
            if (COMBINATORS.contains(name)) {
                renamed.set(name, renameWhere(field.getValue(), names));
            } else {
                renamed.set(names.getOrDefault(name, name), field.getValue());
            }
        }
        return renamed;
    }

    /**
     * An order, with its fields renamed, and each object of several fields split into objects of
     * one field, in order, as the services read them; empty for no order.
     */
    public static String orderBy(JsonNode orderBy, Map<String, String> names) {
        if (orderBy == null || orderBy.isEmpty()) {
            return "";
        }
        ArrayNode order = JsonNodeFactory.instance.arrayNode();
        for (JsonNode item : orderBy) {
            for (Map.Entry<String, JsonNode> field : item.properties()) {
                ObjectNode one = Json.object();
                one.set(names.getOrDefault(field.getKey(), field.getKey()), field.getValue());
                order.add(one);
            }
        }
        return Json.write(order);
    }

    /** A findMany query of these filters, order and page. */
    public static Query findMany(String where, String orderBy, Page page) {
        Query.Builder query = Query.newBuilder().setWhere(where).setOrderBy(orderBy);
        boolean forward = page.first() != null || StringUtils.hasLength(page.after());
        boolean backward = page.last() != null || StringUtils.hasLength(page.before());
        checkSize(page.first());
        checkSize(page.last());
        if ((forward && backward)
                || (page.last() != null && !StringUtils.hasLength(page.before()))) {
            throw ApiError.userInput(ErrorMessages.PAGE_ARGS_MIXED);
        }
        if (backward) {
            query.setBefore(page.before());
            if (page.last() != null) {
                query.setTake(page.last());
            }
        } else {
            if (StringUtils.hasLength(page.after())) {
                query.setAfter(page.after());
            }
            if (page.first() != null) {
                query.setTake(page.first());
            }
        }
        return query.build();
    }

    /** A count query of these filters. */
    public static Query count(String where) {
        return Query.newBuilder().setWhere(where).build();
    }

    private static void checkSize(Integer size) {
        if (size != null && (size < 1 || size > MAX_PAGE_SIZE)) {
            throw ApiError.userInput(ErrorMessages.pageSizeOutOfRange(MAX_PAGE_SIZE));
        }
    }
}
