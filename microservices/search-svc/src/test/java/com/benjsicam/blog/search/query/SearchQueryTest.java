package com.benjsicam.blog.search.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchInput;
import com.benjsicam.blog.proto.search.SearchSort;
import io.grpc.StatusRuntimeException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.opensearch.client.opensearch._types.FieldValue;

class SearchQueryTest {

    @Test
    void takesTheDefaultsOfASearch() {
        SearchQuery query =
                SearchQuery.parse(SearchInput.newBuilder().setQuery("  hello  ").build());

        assertThat(query.text()).isEqualTo("hello");
        assertThat(query.types()).isEmpty();
        assertThat(query.author()).isNull();
        assertThat(query.from()).isNull();
        assertThat(query.sort()).isEqualTo(SearchQuery.Sort.RELEVANCE);
        assertThat(query.size()).isEqualTo(20);
        assertThat(query.after()).isNull();
        assertThat(query.viewer()).isNull();
    }

    @Test
    void readsEveryFilter() {
        SearchQuery query =
                SearchQuery.parse(
                        SearchInput.newBuilder()
                                .setQuery("hello")
                                .addTypes(RecordType.RECORD_TYPE_POST)
                                .addTypes(RecordType.RECORD_TYPE_USER)
                                .setAuthor("0193f1f2-7b8c-7d6e-9f00-1a2b3c4d5e6f")
                                .setFrom("2026-12-01t00:00:00z")
                                .setTo("2026-12-02T08:00:00.5+08:00")
                                .setSort(SearchSort.SEARCH_SORT_NEWEST)
                                .setFirst(50)
                                .setViewer("0193f1f2-7b8c-7d6e-9f00-000000000000")
                                .build());

        assertThat(query.types()).containsExactly("post", "user");
        assertThat(query.from()).isEqualTo(Instant.parse("2026-12-01T00:00:00Z"));
        assertThat(query.to()).isEqualTo(Instant.parse("2026-12-02T00:00:00.5Z"));
        assertThat(query.sort()).isEqualTo(SearchQuery.Sort.NEWEST);
        assertThat(query.size()).isEqualTo(50);
        assertThat(query.viewer()).isNotNull();
    }

    @Test
    void countsTheCharactersOfAQueryNotItsUtf16Units() {
        String emoji = "\uD83D\uDE00".repeat(200);

        assertThat(SearchQuery.parse(SearchInput.newBuilder().setQuery(emoji).build()).text())
                .isEqualTo(emoji);
    }

    @Test
    void roundTripsTheCursorsOfEachOrder() {
        List<FieldValue> relevance =
                List.of(FieldValue.of(1.5), FieldValue.of(1764547200000L), FieldValue.of("post:1"));
        List<FieldValue> newest = List.of(FieldValue.of(1764547200000L), FieldValue.of("user:2"));

        assertThat(
                        SearchCursors.decode(
                                SearchCursors.encode(SearchQuery.Sort.RELEVANCE, relevance),
                                SearchQuery.Sort.RELEVANCE))
                .extracting(FieldValue::_kind)
                .containsExactly(
                        FieldValue.Kind.Double, FieldValue.Kind.Long, FieldValue.Kind.String);
        assertThat(
                        SearchCursors.decode(
                                SearchCursors.encode(SearchQuery.Sort.NEWEST, newest),
                                SearchQuery.Sort.NEWEST))
                .extracting(FieldValue::_toJsonString)
                .containsExactly("1764547200000", "user:2");
    }

    @Test
    void rejectsCursorsThatAreNotOnes() {
        for (String json :
                List.of(
                        "[]",
                        "{\"s\":\"newest\",\"a\":[1]}",
                        "{\"s\":\"newest\",\"a\":[\"1\",\"post:1\"]}",
                        "{\"s\":\"newest\",\"a\":[1,2]}",
                        "{\"s\":\"newest\",\"a\":{}}",
                        "not json")) {
            String token =
                    Base64.getUrlEncoder()
                            .withoutPadding()
                            .encodeToString(json.getBytes(StandardCharsets.UTF_8));
            assertThatThrownBy(() -> SearchCursors.decode(token, SearchQuery.Sort.NEWEST))
                    .isInstanceOf(StatusRuntimeException.class)
                    .hasMessage("INVALID_ARGUMENT: Invalid cursor.");
        }
        String nullValue =
                SearchCursors.encode(
                        SearchQuery.Sort.NEWEST, List.of(FieldValue.NULL, FieldValue.of("post:1")));
        assertThatThrownBy(() -> SearchCursors.decode(nullValue, SearchQuery.Sort.NEWEST))
                .hasMessage("INVALID_ARGUMENT: Invalid cursor.");
    }

    @Test
    void takesQueriesWithOperatorsAsWritten() {
        assertThat(SearchRequests.hasOperators("\"a phrase\"")).isTrue();
        assertThat(SearchRequests.hasOperators("either | or")).isTrue();
        assertThat(SearchRequests.hasOperators("prefix*")).isTrue();
        assertThat(SearchRequests.hasOperators("hello -world")).isTrue();
        assertThat(SearchRequests.hasOperators("well-known words")).isFalse();
    }

    @Test
    void forgivesTyposInShortQueriesOnly() {
        String words = "one two three four five six seven eight nine ten";

        assertThat(
                        SearchRequests.of(
                                        SearchQuery.parse(
                                                SearchInput.newBuilder().setQuery(words).build()),
                                        "x")
                                .query()
                                .bool()
                                .should())
                .hasSize(3);
        assertThat(
                        SearchRequests.of(
                                        SearchQuery.parse(
                                                SearchInput.newBuilder()
                                                        .setQuery(words + " eleven")
                                                        .build()),
                                        "x")
                                .query()
                                .bool()
                                .should())
                .hasSize(2);
    }
}
