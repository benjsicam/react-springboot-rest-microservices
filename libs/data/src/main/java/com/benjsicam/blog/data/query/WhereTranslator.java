package com.benjsicam.blog.data.query;

import com.benjsicam.blog.data.errors.ErrorMessages;
import com.benjsicam.blog.data.errors.InvalidDataException;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * Turns a Prisma where input into a JPA predicate, with Prisma's semantics, for the fields of one
 * entity:
 *
 * <ul>
 *   <li>{@code AND}, {@code OR} and {@code NOT}, each an object or a list of them ({@code NOT} of a
 *       list: none of them holds);
 *   <li>a field compared to a value ({@code {"title": "x"}}), to null ({@code IS NULL}), or to a
 *       filter object: {@code equals}, {@code in}, {@code notIn}, {@code lt}, {@code lte}, {@code
 *       gt}, {@code gte}, {@code not} for every type but booleans (which take {@code equals} and
 *       {@code not}), and {@code contains}, {@code startsWith}, {@code endsWith} and {@code mode:
 *       "insensitive"} for strings.
 * </ul>
 *
 * Any other field, operator or value type is an invalid query. As in SQL (and Prisma), a filter on
 * a value never matches a null field, {@code not} included.
 */
public final class WhereTranslator {

    /**
     * How deep filters may nest: the gateway allows 10 levels, and this keeps a crafted query off
     * the stack.
     */
    static final int MAX_DEPTH = 32;

    private static final char ESCAPE = '\\';

    private final EntityFields fields;

    public WhereTranslator(EntityFields fields) {
        this.fields = fields;
    }

    /**
     * The predicate of a where input, which matches every record when the input is null or empty.
     */
    public Predicate toPredicate(@Nullable JsonNode where, Root<?> root, CriteriaBuilder cb) {
        if (where == null || where.isNull()) {
            return cb.conjunction();
        }
        return new Translation(root, cb).whereInput(where, 0);
    }

    /** One translation, for one query. */
    private final class Translation {
        private final Root<?> root;
        private final CriteriaBuilder cb;

        Translation(Root<?> root, CriteriaBuilder cb) {
            this.root = root;
            this.cb = cb;
        }

        Predicate whereInput(JsonNode where, int depth) {
            if (!where.isObject() || depth > MAX_DEPTH) {
                throw invalidQuery();
            }
            List<Predicate> predicates = new ArrayList<>();
            for (Map.Entry<String, JsonNode> entry : where.properties()) {
                String key = entry.getKey();
                JsonNode value = entry.getValue();
                switch (key) {
                    case "AND" -> predicates.add(cb.and(list(value, depth)));
                    case "OR" ->
                            predicates.add(
                                    value.isArray()
                                            ? cb.or(list(value, depth))
                                            : whereInput(value, depth + 1));
                    case "NOT" -> {
                        for (Predicate predicate : list(value, depth)) {
                            predicates.add(cb.not(predicate));
                        }
                    }
                    default -> predicates.add(field(key, value, depth));
                }
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        }

        private Predicate[] list(JsonNode value, int depth) {
            List<Predicate> predicates = new ArrayList<>();
            if (value.isArray()) {
                for (JsonNode item : value.values()) {
                    predicates.add(whereInput(item, depth + 1));
                }
            } else {
                predicates.add(whereInput(value, depth + 1));
            }
            return predicates.toArray(new Predicate[0]);
        }

        private Predicate field(String name, JsonNode value, int depth) {
            FieldType type = fields.typeOf(name);
            Path<Object> path = root.get(name);
            if (value.isNull()) {
                return cb.isNull(path);
            }
            if (value.isObject()) {
                boolean insensitive = isInsensitive(type, value.get("mode"));
                return filter(path, type, value, insensitive, depth + 1);
            }
            return equal(path, type, value, false);
        }

        private Predicate filter(
                Path<Object> path,
                FieldType type,
                JsonNode filter,
                boolean insensitive,
                int depth) {
            if (depth > MAX_DEPTH) {
                throw invalidQuery();
            }
            List<Predicate> predicates = new ArrayList<>();
            for (Map.Entry<String, JsonNode> entry : filter.properties()) {
                String operator = entry.getKey();
                JsonNode value = entry.getValue();
                switch (operator) {
                    case "equals" ->
                            predicates.add(
                                    value.isNull()
                                            ? cb.isNull(path)
                                            : equal(path, type, value, insensitive));
                    case "in" -> predicates.add(in(path, type, value, insensitive));
                    case "notIn" -> predicates.add(cb.not(in(path, type, value, insensitive)));
                    case "lt", "lte", "gt", "gte" ->
                            predicates.add(compare(operator, path, type, value, insensitive));
                    case "contains", "startsWith", "endsWith" ->
                            predicates.add(like(operator, path, type, value, insensitive));
                    case "not" -> predicates.add(not(path, type, value, insensitive, depth));
                    case "mode" -> {
                        // Read with the filter's other operators (see isInsensitive)
                    }
                    default -> throw invalidQuery();
                }
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        }

        private Predicate not(
                Path<Object> path, FieldType type, JsonNode value, boolean insensitive, int depth) {
            if (value.isNull()) {
                return cb.isNotNull(path);
            }
            if (value.isObject()) {
                return cb.not(filter(path, type, value, insensitive, depth + 1));
            }
            return cb.notEqual(expression(path, insensitive), value(type, value, insensitive));
        }

        private Predicate equal(
                Path<Object> path, FieldType type, JsonNode value, boolean insensitive) {
            return cb.equal(expression(path, insensitive), value(type, value, insensitive));
        }

        private Predicate in(
                Path<Object> path, FieldType type, JsonNode list, boolean insensitive) {
            if (!list.isArray()) {
                throw invalidQuery();
            }
            if (list.isEmpty()) {
                // Prisma: in [] matches nothing (and notIn [] everything)
                return cb.disjunction();
            }
            CriteriaBuilder.In<Object> in = cb.in(expression(path, insensitive));
            for (JsonNode item : list.values()) {
                in.value(value(type, item, insensitive));
            }
            return in;
        }

        // The field's values are of the type its filter values are read as (see value)
        @SuppressWarnings({"unchecked", "rawtypes"})
        private Predicate compare(
                String operator,
                Path<Object> path,
                FieldType type,
                JsonNode value,
                boolean insensitive) {
            if (type == FieldType.BOOLEAN) {
                throw invalidQuery();
            }
            Expression<Comparable> field = (Expression) expression(path, insensitive);
            Comparable bound = (Comparable) value(type, value, insensitive);
            return switch (operator) {
                case "lt" -> cb.lessThan(field, bound);
                case "lte" -> cb.lessThanOrEqualTo(field, bound);
                case "gt" -> cb.greaterThan(field, bound);
                default -> cb.greaterThanOrEqualTo(field, bound);
            };
        }

        private Predicate like(
                String operator,
                Path<Object> path,
                FieldType type,
                JsonNode value,
                boolean insensitive) {
            if (type != FieldType.STRING || !value.isString()) {
                throw invalidQuery();
            }
            String text =
                    escapeLike(
                            insensitive
                                    ? value.stringValue().toLowerCase(Locale.ROOT)
                                    : value.stringValue());
            String pattern =
                    switch (operator) {
                        case "contains" -> "%" + text + "%";
                        case "startsWith" -> text + "%";
                        default -> "%" + text;
                    };
            return cb.like(stringExpression(path, insensitive), pattern, ESCAPE);
        }

        private Expression<?> expression(Path<Object> path, boolean insensitive) {
            return insensitive ? stringExpression(path, true) : path;
        }

        private Expression<String> stringExpression(Path<Object> path, boolean insensitive) {
            Expression<String> text = path.as(String.class);
            return insensitive ? cb.lower(text) : text;
        }
    }

    /** The value of a filter, as the type of its field: anything else is an invalid query. */
    static Object value(FieldType type, JsonNode value, boolean insensitive) {
        switch (type) {
            case UUID:
                if (!value.isString()) {
                    throw invalidQuery();
                }
                return toUuid(value.stringValue());
            case STRING:
                if (!value.isString()) {
                    throw invalidQuery();
                }
                return insensitive
                        ? value.stringValue().toLowerCase(Locale.ROOT)
                        : value.stringValue();
            case INT:
                if (!value.isIntegralNumber() || !value.canConvertToInt()) {
                    throw invalidQuery();
                }
                return value.intValue();
            case BOOLEAN:
                if (!value.isBoolean()) {
                    throw invalidQuery();
                }
                return value.booleanValue();
            case DATE_TIME:
                if (!value.isString()) {
                    throw invalidQuery();
                }
                return toInstant(value.stringValue());
            default:
                throw invalidQuery();
        }
    }

    /**
     * A UUID that a query names: one that is not a UUID is invalid data, as the database would say.
     */
    public static UUID toUuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException error) {
            throw new InvalidDataException();
        }
    }

    private static Instant toInstant(String value) {
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException error) {
            throw invalidQuery();
        }
    }

    private static boolean isInsensitive(FieldType type, @Nullable JsonNode mode) {
        if (mode == null) {
            return false;
        }
        if (type != FieldType.STRING || !mode.isString()) {
            throw invalidQuery();
        }
        return switch (mode.stringValue()) {
            case "insensitive" -> true;
            case "default" -> false;
            default -> throw invalidQuery();
        };
    }

    static String escapeLike(String text) {
        StringBuilder escaped = new StringBuilder(text.length());
        for (char character : text.toCharArray()) {
            if (character == '%' || character == '_' || character == ESCAPE) {
                escaped.append(ESCAPE);
            }
            escaped.append(character);
        }
        return escaped.toString();
    }

    private static InvalidQueryException invalidQuery() {
        return new InvalidQueryException(ErrorMessages.INVALID_QUERY);
    }
}
