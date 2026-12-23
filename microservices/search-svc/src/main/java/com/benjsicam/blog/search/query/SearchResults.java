package com.benjsicam.blog.search.query;

import static com.benjsicam.blog.search.opensearch.IndexedDocument.HIGHLIGHT_POST_TAG;
import static com.benjsicam.blog.search.opensearch.IndexedDocument.HIGHLIGHT_PRE_TAG;

import com.benjsicam.blog.proto.search.Highlight;
import com.benjsicam.blog.proto.search.HighlightPart;
import com.benjsicam.blog.proto.search.SearchHit;
import com.benjsicam.blog.proto.search.SearchPayload;
import com.benjsicam.blog.search.opensearch.HitSource;
import com.benjsicam.blog.search.opensearch.IndexedDocument;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.opensearch.client.opensearch.core.search.Hit;

/** The page of hits of an OpenSearch answer. */
public final class SearchResults {

    /** The fields whose highlights a hit has, in the order they are given. */
    private static final List<String> HIGHLIGHTED = List.of("title", "name", "body", "text");

    private SearchResults() {}

    public static SearchPayload of(SearchQuery query, SearchResponse<HitSource> response) {
        List<Hit<HitSource>> hits = response.hits().hits();
        SearchPayload.Builder payload =
                SearchPayload.newBuilder()
                        .setTotalCount(
                                response.hits().total() == null
                                        ? 0
                                        : response.hits().total().value())
                        .setHasNextPage(hits.size() > query.size());
        for (Hit<HitSource> hit : hits.subList(0, Math.min(hits.size(), query.size()))) {
            payload.addHits(hit(query, hit));
        }
        return payload.build();
    }

    private static SearchHit hit(SearchQuery query, Hit<HitSource> hit) {
        SearchHit.Builder result =
                SearchHit.newBuilder()
                        .setType(IndexedDocument.recordType(hit.source().type()))
                        .setId(hit.source().id())
                        .setScore(hit.score() == null ? 0 : hit.score().floatValue())
                        .setCursor(SearchCursors.encode(query.sort(), hit.sort()));
        Map<String, List<String>> highlights = hit.highlight();
        for (String field : HIGHLIGHTED) {
            List<String> fragments = highlights.get(field);
            if (fragments != null && !fragments.isEmpty()) {
                result.addHighlights(
                        Highlight.newBuilder()
                                .setField(field)
                                .addAllParts(parts(fragments.getFirst())));
            }
        }
        return result.build();
    }

    /** Splits a highlighted fragment into the text between the matches and the matches. */
    static List<HighlightPart> parts(String fragment) {
        List<HighlightPart> parts = new ArrayList<>();
        String rest = fragment;
        while (!rest.isEmpty()) {
            int start = rest.indexOf(HIGHLIGHT_PRE_TAG);
            if (start < 0) {
                parts.add(part(rest, false));
                break;
            }
            if (start > 0) {
                parts.add(part(rest.substring(0, start), false));
            }

            rest = rest.substring(start + HIGHLIGHT_PRE_TAG.length());
            int end = rest.indexOf(HIGHLIGHT_POST_TAG);
            if (end < 0) {
                end = rest.length();
            }

            HighlightPart last = parts.isEmpty() ? null : parts.getLast();
            if (last != null && last.getMatch() && start == 0) {
                // Matches that touch (two words of a phrase) are one part
                parts.set(parts.size() - 1, part(last.getText() + rest.substring(0, end), true));
            } else {
                parts.add(part(rest.substring(0, end), true));
            }

            rest = rest.substring(end);
            if (rest.startsWith(HIGHLIGHT_POST_TAG)) {
                rest = rest.substring(HIGHLIGHT_POST_TAG.length());
            }
        }
        return parts;
    }

    private static HighlightPart part(String text, boolean match) {
        return HighlightPart.newBuilder().setText(text).setMatch(match).build();
    }
}
