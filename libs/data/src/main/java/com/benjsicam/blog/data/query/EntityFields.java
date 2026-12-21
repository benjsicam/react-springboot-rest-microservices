package com.benjsicam.blog.data.query;

import com.benjsicam.blog.data.errors.ErrorMessages;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The fields of an entity that queries may filter, sort and select on, by the names the gateway
 * uses, which are also the names of the entity's attributes. A field that is not here is an invalid
 * query.
 */
public final class EntityFields {

    /** The field every record has, which cursors point at and every page is finally sorted by. */
    public static final String ID = "id";

    private final Map<String, FieldType> types;

    private EntityFields(Map<String, FieldType> types) {
        this.types = Collections.unmodifiableMap(new LinkedHashMap<>(types));
    }

    public static Builder builder() {
        return new Builder();
    }

    /** The type of this field. */
    public FieldType typeOf(String field) {
        FieldType type = types.get(field);
        if (type == null) {
            throw new InvalidQueryException(ErrorMessages.INVALID_QUERY);
        }
        return type;
    }

    public boolean contains(String field) {
        return types.containsKey(field);
    }

    public Set<String> names() {
        return types.keySet();
    }

    /** Builds the fields of an entity, which always has a UUID id. */
    public static final class Builder {
        private final Map<String, FieldType> types = new LinkedHashMap<>();

        private Builder() {
            types.put(ID, FieldType.UUID);
        }

        public Builder field(String name, FieldType type) {
            types.put(name, type);
            return this;
        }

        public EntityFields build() {
            return new EntityFields(types);
        }
    }
}
