package com.benjsicam.blog.gateway.query;

/** The descriptions of the parameters every list shares, for the OpenAPI document. */
public final class QueryDocs {

    public static final String Q =
            "A case-insensitive search of the main text field (name, title or text)";
    public static final String FIRST =
            "The page size, after `after` (or from the start), between 1 and 100 (25 by"
                    + " default). Not with `last` or `before`: a page goes one way";
    public static final String LAST =
            "The page size, before `before` (which it needs), between 1 and 100";
    public static final String BEFORE =
            "The page before this cursor (a previous page's pageInfo.startCursor)";
    public static final String AFTER =
            "The page after this cursor (a previous page's pageInfo.endCursor)";
    public static final String JSON = "application/json";

    private QueryDocs() {}
}
