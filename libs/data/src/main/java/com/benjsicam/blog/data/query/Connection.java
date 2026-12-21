package com.benjsicam.blog.data.query;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** A Relay-style page of records. */
public record Connection<T>(List<Edge<T>> edges, PageInfo pageInfo) {

    public Connection {
        edges = List.copyOf(edges);
    }

    /** The page of these records, in this order, each with the cursor of its id. */
    public static <T> Connection<T> of(
            List<T> records,
            Function<T, String> idOf,
            boolean hasNextPage,
            boolean hasPreviousPage) {
        List<Edge<T>> edges = new ArrayList<>(records.size());
        for (T record : records) {
            edges.add(new Edge<>(record, Cursors.encode(idOf.apply(record))));
        }
        String startCursor = edges.isEmpty() ? "" : edges.getFirst().cursor();
        String endCursor = edges.isEmpty() ? "" : edges.getLast().cursor();
        return new Connection<>(
                edges, new PageInfo(startCursor, endCursor, hasNextPage, hasPreviousPage));
    }

    /** The same page, with each record turned into another type. */
    public <R> Connection<R> map(Function<T, R> mapper) {
        List<Edge<R>> mapped = new ArrayList<>(edges.size());
        for (Edge<T> edge : edges) {
            mapped.add(new Edge<>(mapper.apply(edge.node()), edge.cursor()));
        }
        return new Connection<>(mapped, pageInfo);
    }
}
