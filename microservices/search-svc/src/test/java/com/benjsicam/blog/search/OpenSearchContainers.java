package com.benjsicam.blog.search;

import com.benjsicam.blog.search.opensearch.SearchCluster;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import org.apache.hc.core5.http.HttpHost;
import org.opensearch.client.json.jackson3.JacksonJsonpMapper;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.transport.httpclient5.ApacheHttpClient5TransportBuilder;
import org.opensearch.testcontainers.OpenSearchContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The OpenSearch that the integration tests share, started once for the whole run, with its
 * security plugin off.
 */
public final class OpenSearchContainers {

    public static final OpenSearchContainer<?> OPENSEARCH =
            new OpenSearchContainer<>("opensearchproject/opensearch:3.10.1")
                    .withEnv("OPENSEARCH_JAVA_OPTS", "-Xms512m -Xmx512m")
                    .withEnv("cluster.routing.allocation.disk.threshold_enabled", "false");

    static {
        OPENSEARCH.start();
    }

    private OpenSearchContainers() {}

    /** The address of the cluster, such as http://localhost:32768. */
    public static String url() {
        return OPENSEARCH.getHttpHostAddress();
    }

    /** A client of the cluster. */
    public static OpenSearchClient client() {
        HttpHost host = new HttpHost("http", OPENSEARCH.getHost(), OPENSEARCH.getMappedPort(9200));
        return new OpenSearchClient(
                ApacheHttpClient5TransportBuilder.builder(host)
                        .setMapper(new JacksonJsonpMapper())
                        .build());
    }

    /** The settings and mappings of the search index. */
    public static JsonNode definition() {
        try (InputStream input =
                OpenSearchContainers.class.getResourceAsStream("/search/index.json")) {
            return JsonMapper.shared().readTree(input);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** The cluster, as search-svc sees it. */
    public static SearchCluster cluster() {
        return new SearchCluster(client(), ObservationRegistry.NOOP);
    }
}
