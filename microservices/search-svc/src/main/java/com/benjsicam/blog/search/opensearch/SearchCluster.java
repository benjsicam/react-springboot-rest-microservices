package com.benjsicam.blog.search.opensearch;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.transport.SenderContext;
import jakarta.json.stream.JsonParser;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.StringReader;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.hc.core5.http.impl.EnglishReasonPhraseCatalog;
import org.opensearch.client.json.JsonData;
import org.opensearch.client.json.JsonpDeserializer;
import org.opensearch.client.json.JsonpMapper;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.opensearch.client.opensearch._types.VersionType;
import org.opensearch.client.opensearch._types.mapping.TypeMapping;
import org.opensearch.client.opensearch.core.BulkRequest;
import org.opensearch.client.opensearch.core.BulkResponse;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.opensearch.client.opensearch.core.bulk.BulkOperation;
import org.opensearch.client.opensearch.core.bulk.BulkResponseItem;
import org.opensearch.client.opensearch.indices.IndexSettings;
import org.opensearch.client.opensearch.indices.get_mapping.IndexMappingRecord;
import org.opensearch.client.opensearch.indices.update_aliases.Action;
import org.opensearch.client.transport.httpclient5.ResponseException;
import tools.jackson.databind.JsonNode;

/**
 * The OpenSearch cluster that holds the search index. Each request is a client span named after its
 * operation and target ({@code search blog-search}, {@code bulk blog-search-write}), whose
 * attributes never hold a query or a document: they are users' words.
 *
 * <p>A request is sent again, twice at most, when the cluster cannot be reached or a node is
 * overloaded (429, 502, 503, 504), but not after a timeout: each attempt would wait for the timeout
 * once more, and hold a search until the gateway's deadline, which the timeout is there to prevent.
 */
public class SearchCluster implements AutoCloseable {

    /**
     * How long one request may take, so that a node that hangs fails a search rather than holding
     * it.
     */
    public static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private static final int MAX_RETRIES = 2;
    private static final Set<Integer> RETRY_STATUSES = Set.of(429, 502, 503, 504);

    private final OpenSearchClient client;
    private final ObservationRegistry observations;

    public SearchCluster(OpenSearchClient client, ObservationRegistry observations) {
        this.client = client;
        this.observations = observations;
    }

    /** Closes the client's connections. */
    @Override
    public void close() throws IOException {
        client._transport().close();
    }

    /** Runs a search on an index or alias. */
    public SearchResponse<HitSource> search(SearchRequest request) {
        String target = String.join(",", request.index());
        try {
            return request("search", target, () -> client.search(request, HitSource.class));
        } catch (RuntimeException error) {
            throw SearchUnavailableException.unavailable(error);
        }
    }

    /**
     * Applies actions to the index of a write alias, with external versions: an action older than
     * the document's version (a change indexed twice, the later first) is refused with 409 and
     * changes nothing, which is what it should do. It returns the ids of the actions that failed
     * otherwise, and how many failed of each error type.
     */
    public BulkResult bulk(String alias, List<BulkAction> actions) {
        List<BulkOperation> operations = actions.stream().map(SearchCluster::operation).toList();
        BulkResponse response;
        try {
            // require_alias: if the index is gone, writing must fail rather than create an index
            // without its mappings
            BulkRequest request =
                    BulkRequest.of(
                            bulk -> bulk.index(alias).requireAlias(true).operations(operations));
            response = request("bulk", alias, () -> client.bulk(request));
        } catch (RuntimeException error) {
            throw SearchUnavailableException.unavailable(error);
        }

        List<String> failed = new ArrayList<>();
        Map<String, Integer> failures = new LinkedHashMap<>();
        for (BulkResponseItem item : response.items()) {
            // 409: an older version, which changes nothing; 404 not_found: a delete of a document
            // never indexed
            boolean ignored =
                    item.status() < 300
                            || item.status() == 409
                            || (item.status() == 404 && "not_found".equals(item.result()));
            if (!ignored) {
                String type =
                        item.error() != null ? item.error().type() : String.valueOf(item.status());
                failed.add(item.id());
                failures.merge(type, 1, Integer::sum);
            }
        }

        // require_alias refuses each action when the index is gone: the index is to be created
        // again, not the actions retried one by one
        if (failures.containsKey("index_not_found_exception")) {
            throw new SearchUnavailableException(
                    new OpenSearchStatusException(404, "index_not_found_exception"));
        }
        return new BulkResult(failed, failures);
    }

    private static BulkOperation operation(BulkAction action) {
        if (action.isDelete()) {
            return BulkOperation.of(operation ->
                    operation.delete(delete ->
                            delete.id(action.id())
                                    .version(action.version())
                                    .versionType(VersionType.External)));
        }
        return BulkOperation.of(operation ->
                operation.index(index ->
                        index.id(action.id())
                                .version(action.version())
                                .versionType(VersionType.External)
                                .document(action.document())));
    }

    /** Whether an index exists. */
    public boolean exists(String index) {
        return request(
                "indices.exists",
                index,
                () -> client.indices().exists(exists -> exists.index(index)).value());
    }

    /**
     * Creates an index, with its settings and mappings: an object with {@code settings} and {@code
     * mappings}, as the create index API takes them. An index that exists already is left as it is.
     */
    public void create(String index, JsonNode definition) {
        JsonpMapper mapper = client._transport().jsonpMapper();
        IndexSettings settings =
                read(mapper, IndexSettings._DESERIALIZER, definition.get("settings"));
        TypeMapping mappings = read(mapper, TypeMapping._DESERIALIZER, definition.get("mappings"));
        try {
            request(
                    "indices.create",
                    index,
                    () ->
                            client.indices()
                                    .create(create ->
                                            create.index(index)
                                                    .settings(settings)
                                                    .mappings(mappings)));
        } catch (OpenSearchStatusException error) {
            if (!"resource_already_exists_exception".equals(error.type())) {
                throw error;
            }
        }
    }

    private static <T> T read(
            JsonpMapper mapper, JsonpDeserializer<T> deserializer, JsonNode json) {
        try (JsonParser parser =
                mapper.jsonProvider().createParser(new StringReader(json.toString()))) {
            return deserializer.deserialize(parser, mapper);
        }
    }

    /** Whether an index has every record: whether {@link #markFilled} marked it. */
    public boolean filled(String index) {
        IndexMappingRecord record =
                request(
                                "indices.get_mapping",
                                index,
                                () -> client.indices().getMapping(get -> get.index(index)))
                        .get(index);
        if (record == null || record.mappings() == null) {
            return false;
        }
        JsonData filled = record.mappings().meta().get("filled");
        return filled != null && Boolean.TRUE.equals(filled.to(Boolean.class));
    }

    /**
     * Marks an index as having every record, in its mapping's metadata, so that it survives
     * restarts of search-svc: until then, each start fills it again.
     */
    public void markFilled(String index) {
        request(
                "indices.put_mapping",
                index,
                () ->
                        client.indices()
                                .putMapping(
                                        put -> put.index(index).meta("filled", JsonData.of(true))));
    }

    /** The indices an alias points to: none when it does not exist. */
    public List<String> aliased(String alias) {
        try {
            return List.copyOf(
                    request(
                                    "indices.get_alias",
                                    alias,
                                    () -> client.indices().getAlias(get -> get.name(alias)))
                            .result()
                            .keySet());
        } catch (OpenSearchStatusException error) {
            if (error.status() == 404) {
                return List.of();
            }
            throw error;
        }
    }

    /**
     * Points an alias to one index only, from the indices it pointed to, at once: a search sees the
     * old index or the new one, never neither.
     */
    public void moveAlias(String alias, List<String> from, String index) {
        List<Action> actions = new ArrayList<>();
        for (String old : from) {
            if (!old.equals(index)) {
                actions.add(
                        Action.of(
                                action -> action.remove(remove -> remove.index(old).alias(alias))));
            }
        }
        actions.add(Action.of(action -> action.add(add -> add.index(index).alias(alias))));
        request(
                "indices.update_aliases",
                "_aliases",
                () -> client.indices().updateAliases(update -> update.actions(actions)));
    }

    /** Deletes an index. */
    public void delete(String index) {
        request(
                "indices.delete",
                index,
                () -> client.indices().delete(delete -> delete.index(index)));
    }

    /**
     * Makes what was indexed searchable now, rather than within the index's refresh interval: for
     * tests.
     */
    public void refresh(String target) {
        request(
                "indices.refresh",
                target,
                () -> client.indices().refresh(refresh -> refresh.index(target)));
    }

    /** Checks that the cluster answers, for the health service. */
    public void ping() {
        boolean answered;
        try {
            answered = request("ping", "cluster", () -> client.ping().value());
        } catch (RuntimeException error) {
            throw SearchUnavailableException.unavailable(error);
        }
        if (!answered) {
            throw new SearchUnavailableException(new OpenSearchStatusException(503, "ping"));
        }
    }

    /** A call of the client, which may fail to reach the cluster. */
    @FunctionalInterface
    interface Call<T> {
        T run() throws IOException;
    }

    /**
     * Sends a request, of operation on target (an index or alias, for the span), and again when the
     * cluster cannot be reached or a node is overloaded. An answer with an error status is an
     * {@link OpenSearchStatusException}, and a cluster that cannot be reached a {@link
     * SearchUnavailableException}.
     */
    <T> T request(String operation, String target, Call<T> call) {
        Observation observation =
                Observation.createNotStarted(
                                "opensearch.client.requests",
                                () -> new SenderContext<>((carrier, key, value) -> {}),
                                observations)
                        .contextualName(operation + " " + target)
                        .lowCardinalityKeyValue("db.system.name", "opensearch")
                        .lowCardinalityKeyValue("db.operation.name", operation)
                        .lowCardinalityKeyValue("db.collection.name", target);
        return observation.observe(() -> send(observation, call));
    }

    private <T> T send(Observation observation, Call<T> call) {
        for (int attempt = 0; ; attempt++) {
            RuntimeException failure;
            try {
                return call.run();
            } catch (OpenSearchException error) {
                failure = answer(observation, error.status(), error.error().type());
            } catch (IOException error) {
                ResponseException response = responseOf(error);
                if (response != null) {
                    failure = answer(observation, response.status(), typeOf(response));
                } else if (isTimeout(error) || attempt == MAX_RETRIES) {
                    throw new SearchUnavailableException(error);
                } else {
                    failure = new SearchUnavailableException(error);
                }
            }

            boolean retry =
                    failure instanceof SearchUnavailableException
                            || RETRY_STATUSES.contains(
                                    ((OpenSearchStatusException) failure).status());
            if (!retry || attempt == MAX_RETRIES) {
                throw failure;
            }
            pause(Duration.ofMillis(100L * (attempt + 1)), failure);
        }
    }

    private static OpenSearchStatusException answer(
            Observation observation, int status, String type) {
        observation.highCardinalityKeyValue("http.response.status_code", String.valueOf(status));
        return new OpenSearchStatusException(status, type);
    }

    /**
     * The answer with an error status that the transport did not read as an OpenSearch error (not
     * JSON).
     */
    private static ResponseException responseOf(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof ResponseException response) {
                return response;
            }
        }
        return null;
    }

    /**
     * The type of an answer that the transport does not read (the statuses of an overloaded or
     * unreachable node, such as 502 and 503): the reason phrase of its status.
     */
    private static String typeOf(ResponseException error) {
        String reason =
                EnglishReasonPhraseCatalog.INSTANCE.getReason(error.status(), Locale.ENGLISH);
        return reason != null ? reason : String.valueOf(error.status());
    }

    /** Whether a request was cut short by its timeout, to connect or for the answer. */
    private static boolean isTimeout(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedIOException) {
                return true;
            }
        }
        return false;
    }

    private static void pause(Duration duration, RuntimeException failure) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw failure;
        }
    }
}
