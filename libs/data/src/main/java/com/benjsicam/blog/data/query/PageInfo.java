package com.benjsicam.blog.data.query;

/**
 * Where a page stands: the cursors of its first and last records (empty when it has none), and its
 * neighbours.
 */
public record PageInfo(
        String startCursor, String endCursor, boolean hasNextPage, boolean hasPreviousPage) {}
