package com.benjsicam.blog.search;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchDocument;
import com.benjsicam.blog.search.opensearch.IndexedDocument;
import com.benjsicam.blog.search.opensearch.OpenSearchStatusException;
import com.benjsicam.blog.search.opensearch.SearchUnavailableException;
import io.grpc.Status;
import org.junit.jupiter.api.Test;

class SearchErrorMapperTest {

    private final SearchErrorMapper mapper = new SearchErrorMapper();

    @Test
    void answersUnavailableWhenOpenSearchIs() {
        Status status =
                mapper.map(new SearchUnavailableException(new IllegalStateException("down")))
                        .orElseThrow();

        assertThat(status.getCode()).isEqualTo(Status.Code.UNAVAILABLE);
        assertThat(status.getDescription()).isEqualTo("Search is unavailable.");
        assertThat(mapper.map(new OpenSearchStatusException(400, "parsing_exception"))).isEmpty();
    }

    @Test
    void keepsRefusalsOfTheRequestButNotOfTheCluster() {
        OpenSearchStatusException refused = new OpenSearchStatusException(400, "parsing_exception");

        assertThat(SearchUnavailableException.unavailable(refused)).isSameAs(refused);
        for (int status : new int[] {404, 429, 500}) {
            assertThat(
                            SearchUnavailableException.unavailable(
                                    new OpenSearchStatusException(status, "x")))
                    .isInstanceOf(SearchUnavailableException.class);
        }
        SearchUnavailableException unavailable = new SearchUnavailableException(refused);
        assertThat(SearchUnavailableException.unavailable(unavailable)).isSameAs(unavailable);
        assertThat(SearchUnavailableException.isStatus(new IllegalStateException(), 404)).isFalse();
    }

    @Test
    void indexesRecordsWithoutTheMarksOfAHighlight() {
        IndexedDocument document =
                IndexedDocument.from(
                        SearchDocument.newBuilder()
                                .setType(RecordType.RECORD_TYPE_COMMENT)
                                .setId("1")
                                .setText("a \uE000fake\uE001 match")
                                .build());

        assertThat(document.type()).isEqualTo("comment");
        assertThat(document.key()).isEqualTo("comment:1");
        assertThat(document.text()).isEqualTo("a  fake  match");
        assertThat(document.author()).isNull();
        assertThat(document.title()).isNull();
        assertThat(IndexedDocument.typeName(RecordType.RECORD_TYPE_UNSPECIFIED)).isNull();
        assertThat(IndexedDocument.recordType("other"))
                .isEqualTo(RecordType.RECORD_TYPE_UNSPECIFIED);
    }
}
