package com.benjsicam.blog.gateway.http;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RecordIdTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();

    record Input(@RecordId String id) {}

    @AfterAll
    static void close() {
        FACTORY.close();
    }

    private static Set<ConstraintViolation<Input>> violations(String id) {
        return VALIDATOR.validate(new Input(id));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // The services' UUIDv7 ids
                "01a29a89-6291-7bbc-abdf-bdff3c98ec17",
                "019B4D2E-8A41-7C3E-9F10-2B7D5E6A1C93",
                "9d771144-a385-4769-98e0-1d277211770e",
                "6ba7b810-9dad-11d1-80b4-00c04fd430c8"
            })
    void acceptsAUuidOfAnyVersion(String id) {
        assertThat(violations(id)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "nope",
                "01a29a89-6291-7bbc-abdf-bdff3c98ec1",
                "01a29a8962917bbcabdfbdff3c98ec17"
            })
    void refusesAnythingElse(String id) {
        assertThat(violations(id))
                .singleElement()
                .satisfies(violation ->
                        assertThat(violation.getMessage()).isEqualTo("must be a valid UUID"));
    }
}
