package com.benjsicam.blog.search.query;

import static com.benjsicam.blog.search.ErrorMessages.invalidArgument;

import com.benjsicam.blog.search.ErrorMessages;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;
import org.opensearch.client.opensearch._types.FieldValue;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Where a page of hits ends: the sort values of its last hit, under the order they were sorted by,
 * as base64url JSON ({@code {"s":"relevance","a":[score,createdAt,key]}}).
 */
public final class SearchCursors {

    private static final Pattern BASE64URL = Pattern.compile("^[A-Za-z0-9_-]+$");
    private static final JsonMapper JSON = JsonMapper.shared();

    private SearchCursors() {}

    /** The cursor of a hit, from its sort values. */
    public static String encode(SearchQuery.Sort sort, List<FieldValue> after) {
        ObjectNode cursor = JSON.createObjectNode();
        cursor.put("s", sort.cursorName());
        ArrayNode values = cursor.putArray("a");
        for (FieldValue value : after) {
            if (value.isDouble()) {
                values.add(value.doubleValue());
            } else if (value.isLong()) {
                values.add(value.longValue());
            } else if (value.isString()) {
                values.add(value.stringValue());
            } else {
                values.addNull();
            }
        }
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(cursor.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The sort values of a cursor of this order: a score and a date (relevance), or a date
     * (newest), then the record's key. INVALID_ARGUMENT when it is not one.
     */
    public static List<FieldValue> decode(String token, SearchQuery.Sort sort) {
        JsonNode cursor;
        try {
            if (!BASE64URL.matcher(token).matches()) {
                throw invalidArgument(ErrorMessages.INVALID_CURSOR);
            }
            cursor = JSON.readTree(Base64.getUrlDecoder().decode(token));
        } catch (IllegalArgumentException | JacksonException error) {
            throw invalidArgument(ErrorMessages.INVALID_CURSOR);
        }

        int numbers = sort == SearchQuery.Sort.RELEVANCE ? 2 : 1;
        JsonNode values = cursor.path("a");
        if (!sort.cursorName().equals(cursor.path("s").asString(null))
                || !values.isArray()
                || values.size() != numbers + 1) {
            throw invalidArgument(ErrorMessages.INVALID_CURSOR);
        }

        List<FieldValue> after = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            JsonNode value = values.get(i);
            if (i < numbers && value.isIntegralNumber()) {
                after.add(FieldValue.of(value.longValue()));
            } else if (i < numbers && value.isNumber()) {
                after.add(FieldValue.of(value.doubleValue()));
            } else if (i == numbers && value.isString()) {
                after.add(FieldValue.of(value.stringValue()));
            } else {
                throw invalidArgument(ErrorMessages.INVALID_CURSOR);
            }
        }
        return after;
    }
}
