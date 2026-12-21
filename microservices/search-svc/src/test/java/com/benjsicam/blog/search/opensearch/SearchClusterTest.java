package com.benjsicam.blog.search.opensearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.search.SearchProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.opensearch.client.opensearch.OpenSearchClient;

/** The cluster's requests against a fake OpenSearch, which answers as it is told. */
class SearchClusterTest {

    private HttpServer server;
    private final Deque<Answer> answers = new ConcurrentLinkedDeque<>();
    private final List<String> requests = new ArrayList<>();
    private SearchCluster cluster;

    record Answer(int status, String body, Duration delay) {

        static Answer of(int status, String body) {
            return new Answer(status, body, Duration.ZERO);
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::answer);
        server.start();
        cluster = clusterAt("http://elastic:s3cr%2Bt@127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void tearDown() throws IOException {
        cluster.close();
        server.stop(0);
    }

    private void answer(HttpExchange exchange) throws IOException {
        synchronized (requests) {
            requests.add(
                    exchange.getRequestMethod()
                            + " "
                            + exchange.getRequestURI().getPath()
                            + " "
                            + exchange.getRequestHeaders().getFirst("Authorization"));
        }
        Answer answer = answers.isEmpty() ? Answer.of(200, "{}") : answers.poll();
        try {
            Thread.sleep(answer.delay());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        boolean head = exchange.getRequestMethod().equals("HEAD");
        exchange.sendResponseHeaders(answer.status(), head || body.length == 0 ? -1 : body.length);
        if (!head && body.length > 0) {
            exchange.getResponseBody().write(body);
        }
        exchange.close();
    }

    private static SearchCluster clusterAt(String url) {
        return new SearchCluster(
                new OpenSearchClient(
                        OpenSearchConfiguration.transport(
                                new SearchProperties.OpenSearch(url, null, null))),
                ObservationRegistry.NOOP);
    }

    private static final String SHARDS =
            "{\"_shards\":{\"total\":1,\"successful\":1,\"failed\":0}}";

    private static String error(String type, int status) {
        return "{\"error\":{\"type\":\""
                + type
                + "\",\"reason\":\"a reason that may quote a query\"},\"status\":"
                + status
                + "}";
    }

    @Test
    void sendsTheCredentialsOfTheUrl() {
        cluster.ping();

        // elastic:s3cr+t
        assertThat(requests).containsExactly("HEAD / Basic ZWxhc3RpYzpzM2NyK3Q=");
    }

    @Test
    void retriesAnOverloadedClusterTwice() {
        answers.add(Answer.of(429, error("rejected_execution_exception", 429)));
        answers.add(Answer.of(503, error("unavailable", 503)));
        answers.add(Answer.of(200, SHARDS));

        cluster.refresh("blog-search");

        assertThat(requests).hasSize(3);
    }

    @Test
    void givesUpOnAnOverloadedClusterAfterTwoRetries() {
        for (int i = 0; i < 3; i++) {
            answers.add(Answer.of(503, error("cluster_block_exception", 503)));
        }

        assertThatThrownBy(() -> cluster.refresh("blog-search"))
                .isInstanceOfSatisfying(
                        OpenSearchStatusException.class,
                        error -> {
                            assertThat(error.status()).isEqualTo(503);
                            assertThat(error.type()).isEqualTo("Service Unavailable");
                            assertThat(error.getMessage()).doesNotContain("quote");
                        });
        assertThat(requests).hasSize(3);
    }

    @Test
    void doesNotRetryARequestThatIsWrong() {
        answers.add(Answer.of(400, error("search_phase_execution_exception", 400)));

        assertThatThrownBy(() -> cluster.refresh("blog-search"))
                .isInstanceOf(OpenSearchStatusException.class);
        assertThat(requests).hasSize(1);
    }

    @Test
    void readsAnAnswerThatIsNotJson() {
        answers.add(new Answer(502, "Bad Gateway", Duration.ZERO));
        answers.add(new Answer(502, "Bad Gateway", Duration.ZERO));
        answers.add(new Answer(502, "Bad Gateway", Duration.ZERO));

        assertThatThrownBy(() -> cluster.ping())
                .isInstanceOfSatisfying(
                        SearchUnavailableException.class,
                        error -> {
                            assertThat(SearchUnavailableException.isStatus(error, 502)).isTrue();
                            assertThat(error.getCause()).hasMessageEndingWith("Bad Gateway");
                        });
        assertThat(requests).hasSize(3);
    }

    @Test
    void doesNotRetryARequestThatTimedOut() {
        answers.add(new Answer(200, SHARDS, SearchCluster.REQUEST_TIMEOUT.plusSeconds(1)));

        assertThatThrownBy(() -> cluster.refresh("blog-search"))
                .isInstanceOf(SearchUnavailableException.class);
        assertThat(requests).hasSize(1);
    }

    @Test
    void isUnavailableWhenTheClusterCannotBeReached() throws IOException {
        try (SearchCluster unreachable = clusterAt("http://127.0.0.1:1")) {
            assertThatThrownBy(unreachable::ping).isInstanceOf(SearchUnavailableException.class);
            assertThat(new OpenSearchReadinessCheck(unreachable).isReady()).isFalse();
        }
        assertThat(new OpenSearchReadinessCheck(cluster).isReady()).isTrue();
    }

    @Test
    void readsWhichIndicesAnAliasPointsTo() {
        answers.add(Answer.of(200, "{\"blog-search-v1\":{\"aliases\":{\"blog-search\":{}}}}"));
        answers.add(Answer.of(404, "{\"error\":\"alias [blog-search] missing\",\"status\":404}"));

        assertThat(cluster.aliased("blog-search")).containsExactly("blog-search-v1");
        assertThat(cluster.aliased("blog-search")).isEmpty();
    }

    @Test
    void reportsAMissingIndexAsUnavailableForSearches() {
        answers.add(Answer.of(404, error("index_not_found_exception", 404)));

        assertThatThrownBy(() ->
                        cluster.bulk(
                                "blog-search-write", List.of(new BulkAction("post:1", 1, null))))
                .isInstanceOfSatisfying(
                        SearchUnavailableException.class,
                        error ->
                                assertThat(SearchUnavailableException.isStatus(error, 404))
                                        .isTrue());
    }
}
