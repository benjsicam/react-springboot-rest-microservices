package com.benjsicam.blog.gateway.openapi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * An endpoint that answers a stream of Server-Sent Events, each the JSON of a record of {@code
 * type}.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface EventStream {

    /** The name of the events ({@code event:} field). */
    String event();

    /** The schema of the events' data. */
    String type();
}
