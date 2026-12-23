package com.benjsicam.blog.search.opensearch;

/**
 * One action of a bulk request: a document to index, or one to delete (no document), at a version.
 *
 * @param version the sequence of the change that the action applies: an action older than the
 *     document is refused
 */
public record BulkAction(String id, long version, IndexedDocument document) {

    public boolean isDelete() {
        return document == null;
    }
}
