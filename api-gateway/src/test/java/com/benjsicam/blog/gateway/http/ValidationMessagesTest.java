package com.benjsicam.blog.gateway.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.benjsicam.blog.gateway.posts.PostExpand;
import com.benjsicam.blog.gateway.search.SearchType;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.convert.ConversionFailedException;
import org.springframework.core.convert.TypeDescriptor;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

class ValidationMessagesTest {

    /**
     * As the gateway reads bodies: unknown properties and scalars of the wrong type are refused.
     */
    private static final JsonMapper JSON =
            JsonMapper.builder()
                    .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                    .build();

    record Input(String name, Integer age, List<String> tags, Nested nested) {}

    record Nested(Boolean flag, Map<String, Integer> counts) {}

    private static String messageOf(String json, String prefix) {
        JacksonException error =
                catchThrowableOfType(
                        JacksonException.class, () -> JSON.readValue(json, Input.class));
        return ValidationMessages.of(error, prefix);
    }

    @ParameterizedTest(name = "{0}: {2}")
    @CsvSource(
            delimiter = '|',
            value = {
                "{\"nope\": 1}                        | ''    | property nope should not exist",
                "{\"nested\": {\"nope\": 1}}          | ''    | property nested.nope should not exist",
                "{\"nope\": 1}                        | where | property where.nope should not exist",
                "{\"age\": \"x\"}                     | ''    | age must be an integer",
                "{\"name\": {}}                       | ''    | name must be a string",
                "{\"tags\": \"x\"}                    | ''    | tags must be an array",
                "{\"tags\": [[]]}                     | ''    | tags.0 must be a string",
                "{\"nested\": {\"flag\": \"yes\"}}    | ''    | nested.flag must be a boolean",
                "{\"nested\": 1}                      | where | where.nested must be an object",
                "\"text\"                             | ''    | The body must be an object",
                "\"text\"                             | where | where must be an object",
                "{                                    | ''    | The body is not valid JSON.",
                "{                                    | where | where must be a JSON value."
            })
    void namesTheFieldOfAJsonValueOfTheWrongShape(String json, String prefix, String message) {
        assertThat(messageOf(json, prefix)).isEqualTo(message);
    }

    @Test
    void namesTheFieldThatFailedValidation() {
        FieldError tooMany =
                new FieldError(
                        "params",
                        "first",
                        51,
                        false,
                        null,
                        null,
                        "must be less than or equal to 50");

        assertThat(ValidationMessages.of(tooMany))
                .isEqualTo("first must be less than or equal to 50");
        assertThat(ValidationMessages.of(new ObjectError("params", "Invalid parameters")))
                .isEqualTo("Invalid parameters");
    }

    @Test
    void namesTheFieldThatFailedConversionAndWhatItMustBe() {
        assertThat(
                        ValidationMessages.of(
                                bindingFailure(
                                        "first", new TypeMismatchException("x", Integer.class))))
                .isEqualTo("first must be an integer");
        assertThat(
                        ValidationMessages.of(
                                bindingFailure(
                                        "published",
                                        new TypeMismatchException("x", Boolean.class))))
                .isEqualTo("published must be a boolean");
        assertThat(
                        ValidationMessages.of(
                                bindingFailure(
                                        "type", new TypeMismatchException("x", SearchType.class))))
                .isEqualTo("type must be one of the following values: post, comment, user");
        assertThat(ValidationMessages.of(bindingFailure("where", null)))
                .isEqualTo("where is invalid");
    }

    @Test
    void namesEachValueOfAListThatFailedConversion() {
        TypeDescriptor expands =
                TypeDescriptor.collection(List.class, TypeDescriptor.valueOf(PostExpand.class));
        ConversionFailedException failed =
                new ConversionFailedException(
                        TypeDescriptor.valueOf(String.class),
                        expands,
                        "comments",
                        new IllegalArgumentException());
        TypeMismatchException mismatch = new TypeMismatchException("comments", List.class, failed);

        assertThat(ValidationMessages.of(bindingFailure("expand", mismatch)))
                .isEqualTo("each value in expand must be one of the following values: author");
        assertThat(
                        ValidationMessages.of(
                                bindingFailure(
                                        "ids", new TypeMismatchException("x", String[].class))))
                .isEqualTo("each value in ids is invalid");
    }

    private static FieldError bindingFailure(String field, TypeMismatchException mismatch) {
        FieldError error =
                new FieldError("params", field, "x", true, null, null, "Failed to convert");
        if (mismatch != null) {
            error.wrap(mismatch);
        }
        return error;
    }

    @Test
    void tellsWhatAValueOfATypeMustBe() {
        assertThat(ValidationMessages.expected(long.class)).isEqualTo("must be an integer");
        assertThat(ValidationMessages.expected(String.class)).isEqualTo("must be a string");
        assertThat(ValidationMessages.expected(int[].class)).isEqualTo("must be an array");
        assertThat(ValidationMessages.expected(Map.class)).isEqualTo("must be an object");
        assertThat(ValidationMessages.expected(null)).isEqualTo("is invalid");
    }
}
