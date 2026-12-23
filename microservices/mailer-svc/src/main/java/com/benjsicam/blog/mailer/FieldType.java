package com.benjsicam.blog.mailer;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import tools.jackson.databind.JsonNode;

/**
 * The kinds of value a template's field takes, each read from the template data, or null when it is
 * not one.
 */
public enum FieldType {

    /** Text that is not blank. */
    TEXT {
        @Override
        Object read(JsonNode value) {
            return isText(value) ? value.stringValue() : null;
        }
    },

    /** A link to a web page: a javascript: or data: URL in an email is an attack. */
    URL {
        @Override
        Object read(JsonNode value) {
            if (!isText(value)) {
                return null;
            }
            try {
                URI url = new URI(value.stringValue().strip());
                String scheme =
                        url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
                boolean web =
                        (scheme.equals("https") || scheme.equals("http")) && url.getHost() != null;
                return web ? value.stringValue() : null;
            } catch (URISyntaxException notUrl) {
                return null;
            }
        }
    },

    /** A whole number of minutes, more than none. */
    MINUTES {
        @Override
        Object read(JsonNode value) {
            boolean whole = value != null && value.isNumber() && value.canConvertToExactIntegral();
            return whole && value.canConvertToLong() && value.longValue() > 0
                    ? value.longValue()
                    : null;
        }
    },

    /** Texts, at least one. */
    LIST {
        @Override
        Object read(JsonNode value) {
            if (value == null || !value.isArray() || value.isEmpty()) {
                return null;
            }
            List<String> items = new ArrayList<>();
            for (JsonNode item : value.values()) {
                if (!isText(item)) {
                    return null;
                }
                items.add(item.stringValue());
            }
            return List.copyOf(items);
        }
    };

    /** The value of a field, as the template reads it, or null when the data has no valid one. */
    abstract Object read(JsonNode value);

    private static boolean isText(JsonNode value) {
        return value != null && value.isString() && !value.stringValue().isBlank();
    }
}
