package com.benjsicam.blog.search.opensearch;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The search index: one OpenSearch index per mapping version ({@code blog-search-v1}, ...), a read
 * alias that searches use ({@code blog-search}), and a write alias that indexing uses ({@code
 * blog-search-write}). Both point to the current version, except while it fills: the read alias
 * stays on the previous version until every record is in the new one.
 */
public class SearchIndex {

    /**
     * The version of search/index.json, the index's settings and mappings, which are the same in
     * every implementation of the blog. Change it with them: search-svc then builds an index of the
     * new version beside the one it serves, fills it, and swaps to it.
     */
    public static final int MAPPING_VERSION = 1;

    private static final Logger log = LoggerFactory.getLogger(SearchIndex.class);

    private final SearchCluster cluster;
    private final String alias;
    private final String writeAlias;
    private final String name;
    private final JsonNode definition;

    /**
     * @param prefix the read alias, which names the write alias and the versions too
     */
    public SearchIndex(SearchCluster cluster, String prefix) {
        this.cluster = cluster;
        this.alias = prefix;
        this.writeAlias = prefix + "-write";
        this.name = prefix + "-v" + MAPPING_VERSION;
        this.definition = readDefinition();
    }

    private static JsonNode readDefinition() {
        try (InputStream input = SearchIndex.class.getResourceAsStream("/search/index.json")) {
            if (input == null) {
                throw new IllegalStateException("search/index.json is missing");
            }
            return JsonMapper.shared().readTree(input);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    public SearchCluster cluster() {
        return cluster;
    }

    /** The read alias, which searches use. */
    public String alias() {
        return alias;
    }

    /** The write alias, which indexing uses. */
    public String writeAlias() {
        return writeAlias;
    }

    /** The index of the current version. */
    public String name() {
        return name;
    }

    /**
     * Creates the current version if it does not exist, and points the write alias to it. Returns
     * whether the version is to be filled, because it has not been filled yet: then every record is
     * queued again (see the indexer), and the read alias moves to it once they are all indexed
     * ({@link #promote}, which marks it filled). With no previous version to serve meanwhile, the
     * read alias moves to it at once, and searches find more records as it fills. A fill that
     * stopped before every feed queued its records (a service down, search-svc restarted) starts
     * over.
     */
    public boolean prepare() {
        if (!cluster.exists(name)) {
            cluster.create(name, definition);
            log.atInfo().addKeyValue("index", name).log("Created the search index");
        }

        List<String> writing = cluster.aliased(writeAlias);
        if (!isOnly(writing, name)) {
            cluster.moveAlias(writeAlias, writing, name);
        }

        boolean filled = cluster.filled(name);
        List<String> reading = cluster.aliased(alias);
        if (filled && reading.contains(name)) {
            return false;
        }
        if (reading.isEmpty()) {
            cluster.moveAlias(alias, List.of(), name);
        }
        return true;
    }

    /**
     * Moves the read alias to the current version, once it has every record, marks the version
     * filled, and deletes the versions it leaves.
     */
    public void promote() {
        List<String> reading = cluster.aliased(alias);
        if (!isOnly(reading, name)) {
            cluster.moveAlias(alias, reading, name);
            log.atInfo().addKeyValue("index", name).log("Searches use the new search index");
        }

        // Last: should it fail, the fill starts over, which changes nothing but the time it takes
        cluster.markFilled(name);

        for (String old : reading) {
            if (!old.equals(name)) {
                // The new version serves already: an old one left behind only takes space
                try {
                    cluster.delete(old);
                } catch (RuntimeException error) {
                    log.atWarn()
                            .addKeyValue("index", old)
                            .setCause(error)
                            .log("Failed to delete an old search index");
                }
            }
        }
    }

    private static boolean isOnly(List<String> indices, String index) {
        return indices.size() == 1 && indices.getFirst().equals(index);
    }
}
