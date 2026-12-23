package com.benjsicam.blog.gateway.testing;

import com.benjsicam.blog.proto.commons.PageInfo;
import com.benjsicam.blog.proto.commons.Query;
import com.google.protobuf.FieldMask;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Message;
import com.google.protobuf.util.JsonFormat;
import io.grpc.Status;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * An in-memory table of a fake microservice, used by the gateway's end-to-end tests. It understands
 * just enough of Prisma's where input (equality, null, {@code equals}, {@code in}, {@code
 * contains}, {@code gt}/{@code lt}, {@code not}, {@code AND}, {@code OR} and {@code NOT}) and
 * orderBy input (the first field) to exercise the controllers.
 *
 * <p>Rows are JSON objects, as the messages print: proto3 leaves out a field without presence at
 * its default (a false bool, an empty string), which the services then read as that default.
 */
public final class FakeTable<M extends Message> {

    static final JsonMapper JSON = JsonMapper.builder().build();

    /** A call the gateway made: its method and request. */
    public record Call(String method, Message request, String user) {}

    private final Supplier<Message.Builder> builders;
    private final Set<String> hiddenFromFindUnique;
    private final List<ObjectNode> rows = new CopyOnWriteArrayList<>();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final List<Call> calls = new CopyOnWriteArrayList<>();

    /**
     * @param builders new builders of the table's message
     * @param hiddenFromFindUnique fields that findUnique leaves out, as the users service does with
     *     the password hash
     */
    public FakeTable(Supplier<Message.Builder> builders, Set<String> hiddenFromFindUnique) {
        this.builders = builders;
        this.hiddenFromFindUnique = hiddenFromFindUnique;
    }

    public void reset() {
        rows.clear();
        calls.clear();
    }

    public List<ObjectNode> rows() {
        return rows;
    }

    public List<Call> calls() {
        return calls;
    }

    /** The calls of one method. */
    public List<Call> calls(String method) {
        return calls.stream().filter(call -> call.method().equals(method)).toList();
    }

    /** Adds a row as it is, and answers it as a message. */
    public M insert(Map<String, ?> fields) {
        ObjectNode row = JSON.valueToTree(fields);
        rows.add(row);
        return toMessage(row, Set.of());
    }

    /** The row with an id, to change it in place. */
    public ObjectNode row(String id) {
        return rows.stream()
                .filter(row -> id.equals(text(row, "id")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No row " + id));
    }

    void record(String method, Message request) {
        calls.add(new Call(method, request, FakeBackends.USER.get()));
    }

    /** The rows that match a query, in its order, from its cursor, at most {@code take}. */
    public Page<M> findMany(Query query) {
        List<ObjectNode> matching = sorted(matching(query.getWhere()), query.getOrderBy());
        int from = 0;
        int to = matching.size();
        if (!query.getAfter().isEmpty()) {
            from = indexOf(matching, query.getAfter()) + 1;
        }
        if (!query.getBefore().isEmpty()) {
            to = indexOf(matching, query.getBefore());
        }
        List<ObjectNode> page =
                new ArrayList<>(matching.subList(Math.max(0, from), Math.max(from, to)));
        int take = query.getTake() == 0 ? 25 : query.getTake();
        boolean more = page.size() > take;
        if (more) {
            page =
                    query.getBefore().isEmpty()
                            ? page.subList(0, take)
                            : page.subList(page.size() - take, page.size());
        }
        Set<String> select = Set.copyOf(query.getSelectList());
        List<M> nodes = page.stream().map(row -> toMessage(select(row, select), Set.of())).toList();
        PageInfo pageInfo =
                PageInfo.newBuilder()
                        .setStartCursor(page.isEmpty() ? "" : text(page.getFirst(), "id"))
                        .setEndCursor(page.isEmpty() ? "" : text(page.getLast(), "id"))
                        .setHasNextPage(query.getBefore().isEmpty() ? more : to < matching.size())
                        .setHasPreviousPage(query.getBefore().isEmpty() ? from > 0 : more)
                        .build();
        return new Page<>(nodes, pageInfo);
    }

    public record Page<M>(List<M> nodes, PageInfo pageInfo) {}

    public M findUnique(String id) {
        return rows.stream()
                .filter(row -> id.equals(text(row, "id")))
                .findFirst()
                .map(row -> toMessage(row, hiddenFromFindUnique))
                .orElseThrow(FakeTable::notFound);
    }

    public M findFirst(Query query) {
        List<ObjectNode> matching = sorted(matching(query.getWhere()), query.getOrderBy());
        if (matching.isEmpty()) {
            throw notFound();
        }
        return toMessage(select(matching.getFirst(), Set.copyOf(query.getSelectList())), Set.of());
    }

    public int count(Query query) {
        return matching(query.getWhere()).size();
    }

    /** Adds a row of the fields of an input message, with an id, timestamps and a version. */
    public M create(Message input) {
        ObjectNode row = JSON.createObjectNode();
        String now = Instant.now().toString();
        row.put("id", uuidV7());
        row.setAll(toJson(input));
        row.put("createdAt", now);
        row.put("updatedAt", now);
        row.put("version", 0);
        rows.add(row);
        return toMessage(row, hiddenFromFindUnique);
    }

    /**
     * Changes the fields of the mask (every field set, without one) of a row. A user in the call's
     * metadata must be the row's author, as the services check.
     */
    public M update(String id, Message data, FieldMask mask) {
        ObjectNode row =
                rows.stream()
                        .filter(candidate -> id.equals(text(candidate, "id")))
                        .findFirst()
                        .orElseThrow(FakeTable::notFound);
        String user = FakeBackends.USER.get();
        if (user != null && row.has("author") && !user.equals(text(row, "author"))) {
            throw Status.PERMISSION_DENIED
                    .withDescription("You are not allowed to modify this record.")
                    .asRuntimeException();
        }
        ObjectNode changes = toJson(data);
        if (mask.getPathsCount() == 0) {
            row.setAll(changes);
        } else {
            for (String path : mask.getPathsList()) {
                if (changes.has(path)) {
                    row.set(path, changes.get(path));
                } else {
                    row.remove(path);
                }
            }
        }
        row.put("version", row.path("version").asInt() + 1);
        row.put("updatedAt", Instant.now().toString());
        return toMessage(row, hiddenFromFindUnique);
    }

    public int deleteMany(Query query) {
        List<ObjectNode> doomed = matching(query.getWhere());
        rows.removeAll(doomed);
        return doomed.size();
    }

    /** A new id as the services make them: a UUIDv7 (RFC 9562), its first 48 bits the time. */
    public static String uuidV7() {
        long millis = System.currentTimeMillis();
        long mostSignificant = (millis << 16) | 0x7000L | (RANDOM.nextLong() & 0x0FFFL);
        long leastSignificant = (RANDOM.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(mostSignificant, leastSignificant).toString();
    }

    public static RuntimeException notFound() {
        return Status.NOT_FOUND.withDescription("Record not found.").asRuntimeException();
    }

    private List<ObjectNode> matching(String where) {
        JsonNode filter = where.isEmpty() ? JSON.createObjectNode() : JSON.readTree(where);
        return rows.stream().filter(row -> matches(row, filter)).toList();
    }

    @SuppressWarnings("unchecked")
    M toMessage(ObjectNode row, Set<String> hidden) {
        ObjectNode visible = row.deepCopy();
        hidden.forEach(visible::remove);
        Message.Builder builder = builders.get();
        try {
            JsonFormat.parser().ignoringUnknownFields().merge(visible.toString(), builder);
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalStateException(e);
        }
        return (M) builder.build();
    }

    static ObjectNode toJson(Message message) {
        try {
            return (ObjectNode) JSON.readTree(JsonFormat.printer().print(message));
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ObjectNode select(ObjectNode row, Set<String> fields) {
        if (fields.isEmpty()) {
            return row;
        }
        ObjectNode selected = JSON.createObjectNode();
        fields.forEach(field -> {
            if (row.has(field)) {
                selected.set(field, row.get(field));
            }
        });
        return selected;
    }

    private static int indexOf(List<ObjectNode> rows, String id) {
        for (int i = 0; i < rows.size(); i++) {
            if (id.equals(text(rows.get(i), "id"))) {
                return i;
            }
        }
        return rows.size();
    }

    private static String text(ObjectNode row, String field) {
        JsonNode value = row.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }

    static boolean matches(JsonNode row, JsonNode where) {
        for (Map.Entry<String, JsonNode> entry : where.properties()) {
            String key = entry.getKey();
            JsonNode condition = entry.getValue();
            boolean matched =
                    switch (key) {
                        case "AND" ->
                                clauses(condition).stream()
                                        .allMatch(clause -> matches(row, clause));
                        case "OR" ->
                                clauses(condition).stream()
                                        .anyMatch(clause -> matches(row, clause));
                        case "NOT" ->
                                clauses(condition).stream()
                                        .noneMatch(clause -> matches(row, clause));
                        default -> fieldMatches(row.get(key), condition);
                    };
            if (!matched) {
                return false;
            }
        }
        return true;
    }

    private static List<JsonNode> clauses(JsonNode condition) {
        List<JsonNode> clauses = new ArrayList<>();
        if (condition.isArray()) {
            condition.forEach(clauses::add);
        } else {
            clauses.add(condition);
        }
        return clauses;
    }

    private static boolean fieldMatches(JsonNode value, JsonNode filter) {
        JsonNode actual = value == null ? null : value;
        if (filter.isNull()) {
            return actual == null || actual.isNull();
        }
        if (!filter.isObject()) {
            return equal(actual, filter);
        }
        boolean insensitive = "insensitive".equals(filter.path("mode").asString(""));
        for (Map.Entry<String, JsonNode> entry : filter.properties()) {
            JsonNode operand = entry.getValue();
            boolean matched =
                    switch (entry.getKey()) {
                        case "equals" -> equal(actual, operand);
                        case "not" -> !fieldMatches(actual, operand);
                        case "in" -> contains(operand, actual);
                        case "notIn" -> !contains(operand, actual);
                        case "contains" ->
                                normalize(actual, insensitive)
                                        .contains(normalize(operand, insensitive));
                        case "startsWith" ->
                                normalize(actual, insensitive)
                                        .startsWith(normalize(operand, insensitive));
                        case "endsWith" ->
                                normalize(actual, insensitive)
                                        .endsWith(normalize(operand, insensitive));
                        case "gt" -> present(actual) && compare(actual, operand) > 0;
                        case "gte" -> present(actual) && compare(actual, operand) >= 0;
                        case "lt" -> present(actual) && compare(actual, operand) < 0;
                        case "lte" -> present(actual) && compare(actual, operand) <= 0;
                        case "mode" -> true;
                        default ->
                                throw new IllegalArgumentException(
                                        "Unknown filter " + entry.getKey());
                    };
            if (!matched) {
                return false;
            }
        }
        return true;
    }

    /** Equal, where a missing value is the default of the filter's type, as proto3 reads it. */
    private static boolean equal(JsonNode actual, JsonNode expected) {
        if (expected.isBoolean()) {
            return (actual != null && actual.asBoolean()) == expected.asBoolean();
        }
        if (actual == null || actual.isNull()) {
            return expected.isNull() || (expected.isString() && expected.asString().isEmpty());
        }
        if (expected.isNumber() && actual.isNumber()) {
            return actual.asDouble() == expected.asDouble();
        }
        return Objects.equals(actual.asString(), expected.asString());
    }

    private static boolean contains(JsonNode list, JsonNode value) {
        for (JsonNode item : list) {
            if (equal(value, item)) {
                return true;
            }
        }
        return false;
    }

    private static boolean present(JsonNode value) {
        return value != null && !value.isNull();
    }

    private static String normalize(JsonNode value, boolean insensitive) {
        String text = value == null || value.isNull() ? "" : value.asString();
        return insensitive ? text.toLowerCase(Locale.ROOT) : text;
    }

    /**
     * Numbers by value, anything else as text, a missing value after any other (PostgreSQL's NULLS
     * LAST).
     */
    private static int compare(JsonNode a, JsonNode b) {
        boolean aMissing = a == null || a.isNull();
        boolean bMissing = b == null || b.isNull();
        if (aMissing || bMissing) {
            return aMissing == bMissing ? 0 : aMissing ? 1 : -1;
        }
        if (a.isNumber() && b.isNumber()) {
            return Double.compare(a.asDouble(), b.asDouble());
        }
        return a.asString().compareTo(b.asString());
    }

    private static List<ObjectNode> sorted(List<ObjectNode> rows, String orderBy) {
        if (orderBy.isEmpty()) {
            return rows;
        }
        JsonNode parsed = JSON.readTree(orderBy);
        JsonNode first = parsed.isArray() ? parsed.get(0) : parsed;
        if (first == null || first.isEmpty()) {
            return rows;
        }
        Map.Entry<String, JsonNode> order = first.properties().iterator().next();
        Comparator<ObjectNode> comparator =
                (a, b) -> compare(a.get(order.getKey()), b.get(order.getKey()));
        if ("desc".equals(order.getValue().asString())) {
            comparator = comparator.reversed();
        }
        List<ObjectNode> copy = new ArrayList<>(rows);
        copy.sort(comparator);
        return copy;
    }

    static Map<String, Object> fields(Object... keysAndValues) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            fields.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return fields;
    }
}
