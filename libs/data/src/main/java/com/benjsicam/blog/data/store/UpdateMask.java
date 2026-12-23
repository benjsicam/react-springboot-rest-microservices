package com.benjsicam.blog.data.store;

import com.benjsicam.blog.data.errors.InvalidDataException;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.FieldMask;
import com.google.protobuf.Message;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The fields an update changes. With an update mask, the fields it names, each set to its value in
 * the data or, when the data leaves it out, cleared: that is how a caller clears an optional field.
 * Without one, the fields the data sets. A field the record does not let an update change is
 * invalid data.
 */
public final class UpdateMask {

    private UpdateMask() {}

    /** The names of the fields to change, among the writable ones. */
    public static Set<String> fieldsToChange(FieldMask mask, Message data, Set<String> writable) {
        Set<String> fields = new LinkedHashSet<>();
        if (mask.getPathsCount() > 0) {
            for (String path : mask.getPathsList()) {
                if (!writable.contains(path)) {
                    throw new InvalidDataException();
                }
                fields.add(path);
            }
            return fields;
        }
        for (String name : writable) {
            FieldDescriptor field = data.getDescriptorForType().findFieldByName(name);
            boolean isSet =
                    field.hasPresence()
                            ? data.hasField(field)
                            : !data.getField(field).equals(field.getDefaultValue());
            if (isSet) {
                fields.add(name);
            }
        }
        return fields;
    }
}
