package com.benjsicam.blog.gateway.events;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Message;
import com.google.protobuf.util.JsonFormat;

/** The records the events carry, as the JSON of their protobuf messages. */
public final class EventPayloads {

    private static final JsonFormat.Printer PRINTER =
            JsonFormat.printer().omittingInsignificantWhitespace();
    private static final JsonFormat.Parser PARSER = JsonFormat.parser().ignoringUnknownFields();

    private EventPayloads() {}

    public static String write(Message record) {
        try {
            return PRINTER.print(record);
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalArgumentException("Not a record of an event: " + e.getMessage(), e);
        }
    }

    /**
     * The record of an event, read into a builder of its message, such as {@code
     * Post.newBuilder()}.
     */
    @SuppressWarnings("unchecked")
    public static <M extends Message> M read(String payload, Message.Builder builder) {
        try {
            PARSER.merge(payload, builder);
            return (M) builder.build();
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalArgumentException("Not a record of an event: " + e.getMessage(), e);
        }
    }
}
