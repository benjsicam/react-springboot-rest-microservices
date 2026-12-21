package com.benjsicam.blog.gateway.http;

import static java.lang.annotation.ElementType.ANNOTATION_TYPE;
import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.RECORD_COMPONENT;
import static java.lang.annotation.ElementType.TYPE_USE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import org.hibernate.validator.constraints.UUID;

/**
 * The id of a record: a UUID of any version, in either letter case. The services make UUIDv7 ids,
 * which Hibernate Validator's {@link UUID} alone refuses (it allows versions 1 to 5 by default).
 */
@Documented
@Constraint(validatedBy = {})
@ReportAsSingleViolation
@UUID(
        version = {1, 2, 3, 4, 5, 6, 7, 8},
        letterCase = UUID.LetterCase.INSENSITIVE)
@Target({FIELD, METHOD, PARAMETER, RECORD_COMPONENT, TYPE_USE, ANNOTATION_TYPE})
@Retention(RUNTIME)
public @interface RecordId {

    String message() default "must be a valid UUID";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
