package com.benjsicam.blog.gateway.query;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * JSON for the {@code where} and {@code orderBy} of the calls to the microservices, which take them
 * as JSON text (see commons.proto's Query).
 */
public final class Json {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private Json() {}

    /** A value as JSON text, such as a filter built from maps and lists. */
    public static String write(Object value) {
        return MAPPER.writeValueAsString(value);
    }

    /** A filter of one field's value, such as {@code {"email":"jane@example.com"}}. */
    public static String whereEquals(String field, Object value) {
        ObjectNode where = object();
        where.set(field, MAPPER.valueToTree(value));
        return write(where);
    }

    public static ObjectNode object() {
        return JsonNodeFactory.instance.objectNode();
    }

    public static JsonNode read(String text) {
        return MAPPER.readTree(text);
    }

    public static JsonNode valueToTree(Object value) {
        return MAPPER.valueToTree(value);
    }
}
