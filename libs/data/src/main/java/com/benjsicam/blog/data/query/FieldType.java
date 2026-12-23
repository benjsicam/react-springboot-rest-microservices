package com.benjsicam.blog.data.query;

/** The type of a record field, which decides the filters it takes and how their values are read. */
public enum FieldType {
    UUID,
    STRING,
    INT,
    BOOLEAN,
    DATE_TIME
}
