package com.benjsicam.blog.data.store;

import com.google.protobuf.Message;
import java.util.Set;

/** Turns a record into the message the service answers with. */
@FunctionalInterface
public interface RecordMapper<E, M extends Message> {

    /**
     * The message of this record.
     *
     * @param select the fields the caller selected, empty when it selected none: a mapper may leave out a field that
     *     is never sent unless it is selected (a password hash, for instance)
     */
    M toMessage(E record, Set<String> select);
}
