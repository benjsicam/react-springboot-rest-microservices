package com.benjsicam.blog.mailer;

import com.benjsicam.blog.proto.mailer.SendMailInput;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks a request to send a mail: INVALID_ARGUMENT, with a message for the caller, when it is not
 * one.
 */
public final class MailRequests {

    static final String UNKNOWN_TEMPLATE = "Unknown template.";
    static final String INVALID_RECIPIENT = "The recipient must be one email address.";
    static final String DATA_NOT_JSON = "The template data is not JSON.";
    static final String DATA_NOT_OBJECT = "The template data must be a JSON object.";

    private static final JsonMapper JSON =
            JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private MailRequests() {}

    public static Mail parse(SendMailInput input) {
        MailTemplate template =
                MailTemplate.named(input.getTemplate())
                        .orElseThrow(() -> invalidArgument(UNKNOWN_TEMPLATE));

        if (!Addresses.isSingleAddress(input.getTo())) {
            throw invalidArgument(INVALID_RECIPIENT);
        }

        JsonNode data;
        try {
            data = JSON.readTree(input.getData().toByteArray());
        } catch (JacksonException notJson) {
            throw invalidArgument(DATA_NOT_JSON);
        }
        if (data == null || data.isMissingNode()) {
            throw invalidArgument(DATA_NOT_JSON);
        }
        if (!data.isObject()) {
            throw invalidArgument(DATA_NOT_OBJECT);
        }

        return new Mail(template, input.getTo(), context(template, data));
    }

    /**
     * The context of a template: its fields, taken from the data. Fields the template does not
     * declare are dropped, so that nothing but its own fields reaches it.
     */
    private static Map<String, Object> context(MailTemplate template, JsonNode data) {
        Map<String, Object> context = new LinkedHashMap<>();
        for (Map.Entry<String, FieldType> field : template.fields().entrySet()) {
            Object value = field.getValue().read(data.get(field.getKey()));
            if (value == null) {
                throw invalidArgument("The template data has no valid " + field.getKey() + ".");
            }
            context.put(field.getKey(), value);
        }
        return context;
    }

    private static StatusRuntimeException invalidArgument(String message) {
        return Status.INVALID_ARGUMENT.withDescription(message).asRuntimeException();
    }
}
