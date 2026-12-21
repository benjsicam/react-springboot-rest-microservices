package com.benjsicam.blog.gateway.http;

import java.util.Collection;
import java.util.List;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.convert.ConversionFailedException;
import org.springframework.core.convert.TypeDescriptor;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/** The messages of invalid parameters and bodies, one per problem, each naming the field it is about. */
public final class ValidationMessages {

    private ValidationMessages() {}

    /** The message of a field that failed validation or conversion, such as "first must be an integer". */
    public static String of(ObjectError error) {
        if (!(error instanceof FieldError fieldError)) {
            return error.getDefaultMessage();
        }
        String field = fieldError.getField();
        if (fieldError.isBindingFailure()) {
            TypeDescriptor target = targetOf(fieldError);
            if (target != null && target.isCollection() && target.getElementTypeDescriptor() != null) {
                return "each value in " + field + " " + expected(target.getElementTypeDescriptor().getType());
            }
            return field + " " + expected(target == null ? null : target.getType());
        }
        return field + " " + fieldError.getDefaultMessage();
    }

    /**
     * The message of a JSON value of the wrong shape: an unknown property, a value of the wrong type, or JSON that is
     * not valid. {@code prefix} names the parameter the JSON came in ("where"), or is empty for a body.
     */
    public static String of(JacksonException error, String prefix) {
        String path = path(error, prefix);
        if (error instanceof UnrecognizedPropertyException unknown) {
            return "property " + join(path(error.getPath().subList(0, error.getPath().size() - 1), prefix),
                            unknown.getPropertyName())
                    + " should not exist";
        }
        if (error instanceof InvalidFormatException || error instanceof MismatchedInputException) {
            Class<?> target = ((MismatchedInputException) error).getTargetType();
            return (path.isEmpty() ? (prefix.isEmpty() ? "The body" : prefix) : path) + " " + expected(target);
        }
        return prefix.isEmpty() ? "The body is not valid JSON." : ErrorMessages.invalidJson(prefix);
    }

    /** What a value of a type must be, such as "must be an integer". */
    static String expected(Class<?> type) {
        if (type == null) {
            return "is invalid";
        }
        if (type.isEnum()) {
            return "must be one of the following values: " + ApiEnum.values(type);
        }
        if (type == Integer.class || type == int.class || type == Long.class || type == long.class) {
            return "must be an integer";
        }
        if (type == Boolean.class || type == boolean.class) {
            return "must be a boolean";
        }
        if (type == String.class) {
            return "must be a string";
        }
        if (type.isArray() || Collection.class.isAssignableFrom(type)) {
            return "must be an array";
        }
        return "must be an object";
    }

    private static TypeDescriptor targetOf(FieldError error) {
        if (!error.contains(TypeMismatchException.class)) {
            return null;
        }
        TypeMismatchException mismatch = error.unwrap(TypeMismatchException.class);
        if (mismatch.getCause() instanceof ConversionFailedException failed) {
            return failed.getTargetType();
        }
        return mismatch.getRequiredType() == null ? null : TypeDescriptor.valueOf(mismatch.getRequiredType());
    }

    private static String path(JacksonException error, String prefix) {
        return path(error.getPath(), prefix);
    }

    private static String path(List<JacksonException.Reference> references, String prefix) {
        String path = prefix;
        for (JacksonException.Reference reference : references) {
            String part = reference.getPropertyName() != null
                    ? reference.getPropertyName()
                    : String.valueOf(reference.getIndex());
            path = join(path, part);
        }
        return path;
    }

    private static String join(String path, String part) {
        return path.isEmpty() ? part : path + "." + part;
    }
}
