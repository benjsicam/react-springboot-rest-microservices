package com.benjsicam.blog.search.query;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.proto.search.HighlightPart;
import org.junit.jupiter.api.Test;

class SearchResultsTest {

    @Test
    void splitsAFragmentIntoTextAndMatches() {
        assertThat(SearchResults.parts("\uE000Hello\uE001 world"))
                .containsExactly(part("Hello", true), part(" world", false));
        assertThat(SearchResults.parts("say \uE000hello\uE001 and \uE000bye\uE001"))
                .containsExactly(
                        part("say ", false),
                        part("hello", true),
                        part(" and ", false),
                        part("bye", true));
    }

    @Test
    void joinsMatchesThatTouch() {
        assertThat(SearchResults.parts("a \uE000quick\uE001\uE000 brown\uE001 fox"))
                .containsExactly(part("a ", false), part("quick brown", true), part(" fox", false));
    }

    @Test
    void endsAMatchWithoutItsEndAtTheEndOfTheFragment() {
        assertThat(SearchResults.parts("cut \uE000off"))
                .containsExactly(part("cut ", false), part("off", true));
        assertThat(SearchResults.parts("")).isEmpty();
        assertThat(SearchResults.parts("no match")).containsExactly(part("no match", false));
    }

    private static HighlightPart part(String text, boolean match) {
        return HighlightPart.newBuilder().setText(text).setMatch(match).build();
    }
}
