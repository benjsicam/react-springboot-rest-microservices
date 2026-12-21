package com.benjsicam.blog.data.query;

/** One field of an orderBy argument, and its direction. */
public record SortField(String field, boolean ascending) {

    public static SortField asc(String field) {
        return new SortField(field, true);
    }

    public static SortField desc(String field) {
        return new SortField(field, false);
    }

    /** The same field, sorted the other way. */
    public SortField reversed() {
        return new SortField(field, !ascending);
    }
}
