package com.benjsicam.blog.search;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The settings of search-svc.
 *
 * @param index the name of the search index's read alias, and the prefix of its write alias and
 *     versions
 * @param pollInterval how often the indexer reads a feed while it is idle
 * @param opensearch where the OpenSearch cluster is
 */
@ConfigurationProperties("blog.search")
public record SearchProperties(
        @DefaultValue("blog-search") String index,
        @DefaultValue("1s") Duration pollInterval,
        @DefaultValue OpenSearch opensearch) {

    /**
     * @param url the cluster's address, such as http://opensearch:9200, which may hold the
     *     credentials
     * @param username overrides the user of the url
     * @param password overrides the password of the url
     */
    public record OpenSearch(
            @DefaultValue("http://localhost:9200") String url, String username, String password) {}
}
