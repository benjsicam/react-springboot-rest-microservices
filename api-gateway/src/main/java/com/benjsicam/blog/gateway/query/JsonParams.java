package com.benjsicam.blog.gateway.query;

import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.http.ErrorMessages;
import com.benjsicam.blog.gateway.http.ValidationMessages;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The query parameters that hold JSON, such as {@code where} and {@code orderBy}: parsed, bounded
 * in depth, and checked against the class of their input as strictly as a body (no unknown field,
 * no value of the wrong type), so that a mistake is answered BAD_REQUEST before any microservice is
 * called.
 */
@Component
public class JsonParams {

    /** How deep a filter may nest: each AND, OR, NOT and filter object is a level. */
    public static final int MAX_DEPTH = 10;

    private static final JsonMapper STRICT =
            JsonMapper.builder()
                    .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                    .build();

    private final Validator validator;

    public JsonParams(Validator validator) {
        this.validator = validator;
    }

    /**
     * An object parameter (a filter), checked against {@code type}; {@code null} when it was not
     * sent.
     */
    public JsonNode object(String name, String text, Class<?> type) {
        JsonNode node = parse(name, text);
        if (node == null) {
            return null;
        }
        if (!node.isObject()) {
            throw ApiError.badRequest(List.of(name + " must be an object"));
        }
        check(name, node, type);
        return node;
    }

    /**
     * A list parameter (an order), each item checked against {@code itemType}; {@code null} when it
     * was not sent.
     */
    public JsonNode list(String name, String text, Class<?> itemType) {
        JsonNode node = parse(name, text);
        if (node == null) {
            return null;
        }
        if (!node.isArray()) {
            throw ApiError.badRequest(List.of(name + " must be an array"));
        }
        for (int i = 0; i < node.size(); i++) {
            JsonNode item = node.get(i);
            String path = name + "." + i;
            if (!item.isObject()) {
                throw ApiError.badRequest(List.of(path + " must be an object"));
            }
            check(path, item, itemType);
        }
        return node;
    }

    private static JsonNode parse(String name, String text) {
        if (text == null) {
            return null;
        }
        JsonNode node;
        try {
            node = STRICT.readTree(text);
        } catch (JacksonException e) {
            throw ApiError.badRequest(List.of(ErrorMessages.invalidJson(name)));
        }
        if (node == null || node.isMissingNode()) {
            throw ApiError.badRequest(List.of(ErrorMessages.invalidJson(name)));
        }
        if (depthOf(node) > MAX_DEPTH) {
            throw ApiError.badRequest(List.of(ErrorMessages.tooDeep(name, MAX_DEPTH)));
        }
        return node;
    }

    private void check(String path, JsonNode node, Class<?> type) {
        Object value;
        try {
            value = STRICT.treeToValue(node, type);
        } catch (JacksonException e) {
            throw ApiError.badRequest(List.of(ValidationMessages.of(e, path)));
        }
        List<String> messages = new ArrayList<>();
        validator.validate(value).stream()
                .sorted(Comparator.comparing(violation -> violation.getPropertyPath().toString()))
                .forEach(violation -> messages.add(message(path, violation)));
        if (!messages.isEmpty()) {
            throw ApiError.badRequest(messages);
        }
    }

    private static String message(String path, ConstraintViolation<Object> violation) {
        // Hibernate Validator names list items "in[0].<list element>": the API names them in.0
        String property =
                violation
                        .getPropertyPath()
                        .toString()
                        .replaceAll("\\[(\\d+)]", ".$1")
                        .replace(".<list element>", "");
        return path + "." + property + " " + violation.getMessage();
    }

    /**
     * How deep a JSON value nests: 0 for a scalar, 1 for an object or array of scalars, and so on.
     */
    static int depthOf(JsonNode node) {
        if (!node.isContainer()) {
            return 0;
        }
        int deepest = 0;
        for (JsonNode child : node.values()) {
            deepest = Math.max(deepest, depthOf(child));
        }
        return 1 + deepest;
    }
}
