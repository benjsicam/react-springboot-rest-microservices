package com.benjsicam.blog.gateway.http;

import org.springframework.core.convert.converter.Converter;
import org.springframework.core.convert.converter.ConverterFactory;

/** Reads the {@link ApiEnum} values of query parameters, such as {@code expand=author}. */
@SuppressWarnings({"unchecked", "rawtypes"})
public class ApiEnumConverterFactory implements ConverterFactory<String, ApiEnum> {

    @Override
    public <T extends ApiEnum> Converter<String, T> getConverter(Class<T> targetType) {
        return value -> {
            T constant = (T) ApiEnum.fromValue((Class) targetType, value.trim());
            if (constant == null) {
                throw new IllegalArgumentException(
                        "Not one of " + ApiEnum.values(targetType) + ": " + value);
            }
            return constant;
        };
    }
}
