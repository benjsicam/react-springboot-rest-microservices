package com.benjsicam.blog.search;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * search-svc: full-text search of the blog's posts, comments and users (by name) over gRPC, from an
 * OpenSearch index that it keeps up to date with the search feeds of the users, posts and comments
 * services.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class SearchServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(SearchServiceApplication.class, args);
    }
}
