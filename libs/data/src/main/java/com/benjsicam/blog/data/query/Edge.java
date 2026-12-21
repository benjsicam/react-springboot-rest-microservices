package com.benjsicam.blog.data.query;

/** A record of a page, with the cursor that points at it. */
public record Edge<T>(T node, String cursor) {}
