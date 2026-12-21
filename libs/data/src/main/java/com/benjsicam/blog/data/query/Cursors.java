package com.benjsicam.blog.data.query;

import com.benjsicam.blog.data.errors.ErrorMessages;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The cursors of pages: the id of a record, as {@code {"id":"..."}} in unpadded base64url, which the gateway and the
 * web app treat as opaque.
 */
public final class Cursors {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private Cursors() {}

    public static String encode(String id) {
        String json =
                JSON.writeValueAsString(
                        JsonNodeFactory.instance.objectNode().put(EntityFields.ID, id));
        return ENCODER.encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    /** The id a cursor points at. */
    public static String decode(String cursor) {
        try {
            JsonNode node =
                    JSON.readTree(new String(DECODER.decode(cursor), StandardCharsets.UTF_8));
            JsonNode id = node.get(EntityFields.ID);
            if (id == null || !id.isString() || id.stringValue().isEmpty()) {
                throw invalid();
            }
            return id.stringValue();
        } catch (RuntimeException error) {
            throw invalid();
        }
    }

    private static InvalidQueryException invalid() {
        return new InvalidQueryException(ErrorMessages.INVALID_CURSOR);
    }
}
