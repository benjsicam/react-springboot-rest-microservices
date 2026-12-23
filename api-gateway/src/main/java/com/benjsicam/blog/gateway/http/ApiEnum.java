package com.benjsicam.blog.gateway.http;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * An enum of the API, whose values are written in JSON and in query strings as the API names them
 * ({@code author}, {@code newest}), not as the Java constants are named.
 */
public interface ApiEnum {

    @JsonValue
    String value();

    /** The constant of an enum with this value, or {@code null}. */
    static <E extends Enum<E> & ApiEnum> E fromValue(Class<E> type, String value) {
        for (E constant : type.getEnumConstants()) {
            if (constant.value().equals(value)) {
                return constant;
            }
        }
        return null;
    }

    /** The values of an enum, comma-separated, for error messages. */
    static String values(Class<?> type) {
        return Arrays.stream(type.getEnumConstants())
                .map(constant ->
                        constant instanceof ApiEnum apiEnum ? apiEnum.value() : constant.toString())
                .collect(Collectors.joining(", "));
    }
}
