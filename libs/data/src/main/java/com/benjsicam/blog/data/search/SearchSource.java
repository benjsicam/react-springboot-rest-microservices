package com.benjsicam.blog.data.search;

import com.benjsicam.blog.proto.search.SearchDocument;
import java.util.List;
import java.util.UUID;

/** A table whose records are searchable: users, posts or comments. */
public interface SearchSource {

    /** The table's name, in the service's schema. */
    String table();

    /**
     * The records of these ids that exist, as the search index keeps them: read from the database,
     * never from the cache, which may lag behind it.
     */
    List<SearchDocument> load(List<UUID> ids);
}
