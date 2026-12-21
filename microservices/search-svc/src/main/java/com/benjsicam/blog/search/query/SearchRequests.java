package com.benjsicam.blog.search.query;

import static com.benjsicam.blog.search.opensearch.IndexedDocument.HIGHLIGHT_POST_TAG;
import static com.benjsicam.blog.search.opensearch.IndexedDocument.HIGHLIGHT_PRE_TAG;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.opensearch.client.json.JsonData;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.SortOptions;
import org.opensearch.client.opensearch._types.SortOrder;
import org.opensearch.client.opensearch._types.query_dsl.Operator;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch._types.query_dsl.SimpleQueryStringFlags;
import org.opensearch.client.opensearch._types.query_dsl.TextQueryType;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.opensearch.client.opensearch.core.search.HighlightField;

/**
 * The OpenSearch search of a query: what it may find (the filters), how it matches (the query), how
 * the hits are ordered and paged, and the highlights of each.
 */
public final class SearchRequests {

    /** The fields a query searches, a title or name weighing three times a body or comment. */
    static final List<String> FIELDS = List.of("title^3", "name^3", "body", "text");

    /** The most words that are matched with typos forgiven: each is a query of its own. */
    private static final int MAX_FUZZY_TERMS = 10;

    /** The length, in characters, of the text of a body or comment around its matches. */
    private static final int SNIPPET_LENGTH = 160;

    private static final String SIMPLE_QUERY_FLAGS =
            "AND|OR|NOT|PHRASE|PRECEDENCE|WHITESPACE|ESCAPE|PREFIX";
    private static final Pattern OPERATORS = Pattern.compile("[\"|+*()~]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private SearchRequests() {}

    /** The search of a query on an index or alias. */
    public static SearchRequest of(SearchQuery query, String target) {
        HighlightField whole = HighlightField.of(field -> field.numberOfFragments(0));
        HighlightField snippet =
                HighlightField.of(field ->
                        field.fragmentSize(SNIPPET_LENGTH)
                                .numberOfFragments(1)
                                .noMatchSize(SNIPPET_LENGTH));

        return SearchRequest.of(search -> {
            search.index(target)
                    // One more than the page, to know whether there is a next page
                    .size(query.size() + 1)
                    .trackTotalHits(total -> total.enabled(true))
                    .trackScores(true)
                    .source(source -> source.filter(filter -> filter.includes("type", "id")))
                    .query(root ->
                            root.bool(bool ->
                                    bool.filter(filters(query))
                                            .should(matches(query.text()))
                                            .minimumShouldMatch("1")))
                    .sort(sort(query.sort()))
                    .highlight(highlight ->
                            highlight
                                    .preTags(HIGHLIGHT_PRE_TAG)
                                    .postTags(HIGHLIGHT_POST_TAG)
                                    // The words of a phrase are matched in the .exact fields:
                                    // highlighted in the fields too
                                    .requireFieldMatch(false)
                                    .fields("title", whole)
                                    .fields("name", whole)
                                    .fields("body", snippet)
                                    .fields("text", snippet));
            if (query.after() != null) {
                search.searchAfter(query.after());
            }
            return search;
        });
    }

    /**
     * What a query may find: drafts, and the comments on them, only for their owner; then its own
     * filters.
     */
    private static List<Query> filters(SearchQuery query) {
        List<Query> visible = new ArrayList<>();
        visible.add(term("draft", FieldValue.FALSE));
        if (query.viewer() != null) {
            visible.add(term("owner", FieldValue.of(query.viewer())));
        }

        List<Query> filters = new ArrayList<>();
        filters.add(Query.of(q -> q.bool(bool -> bool.should(visible).minimumShouldMatch("1"))));
        if (!query.types().isEmpty()) {
            List<FieldValue> types = query.types().stream().map(FieldValue::of).toList();
            filters.add(
                    Query.of(q ->
                            q.terms(terms ->
                                    terms.field("type").terms(values -> values.value(types)))));
        }
        if (query.author() != null) {
            filters.add(term("author", FieldValue.of(query.author())));
        }
        if (query.from() != null || query.to() != null) {
            filters.add(
                    Query.of(q ->
                            q.range(range -> {
                                range.field("createdAt");
                                if (query.from() != null) {
                                    range.gte(JsonData.of(query.from().toString()));
                                }
                                if (query.to() != null) {
                                    range.lt(JsonData.of(query.to().toString()));
                                }
                                return range;
                            })));
        }
        return filters;
    }

    /**
     * How a query matches: every word, in any of the fields, as written (stemmed: "posts" finds
     * "post"), and "a phrase" exactly. A query without operators also matches its words with a typo
     * or two forgiven, and its last word as the start of one, as the user types it.
     */
    private static List<Query> matches(String text) {
        List<Query> should = new ArrayList<>();
        should.add(
                Query.of(q ->
                        q.simpleQueryString(simple ->
                                simple.query(text)
                                        .fields(FIELDS)
                                        .defaultOperator(Operator.And)
                                        .flags(
                                                SimpleQueryStringFlags.of(flags ->
                                                        flags.multiple(SIMPLE_QUERY_FLAGS)))
                                        .quoteFieldSuffix(".exact")
                                        .lenient(true)
                                        .boost(2f))));

        if (!hasOperators(text)) {
            List<String> words = words(text);
            if (words.size() <= MAX_FUZZY_TERMS) {
                List<Query> fuzzy = new ArrayList<>();
                for (String word : words) {
                    fuzzy.add(
                            Query.of(q ->
                                    q.multiMatch(match ->
                                            match.query(word)
                                                    .fields(FIELDS)
                                                    .fuzziness("AUTO")
                                                    .prefixLength(1)
                                                    .maxExpansions(25))));
                }
                should.add(Query.of(q -> q.bool(bool -> bool.must(fuzzy))));
            }
            should.add(
                    Query.of(q ->
                            q.multiMatch(match ->
                                    match.query(text)
                                            .type(TextQueryType.BoolPrefix)
                                            .fields(FIELDS)
                                            .operator(Operator.And))));
        }
        return should;
    }

    /**
     * Whether a query uses the syntax of simple_query_string ("phrase", -word, either|or, prefix*,
     * (...)): it is then taken as written, without forgiving typos.
     */
    static boolean hasOperators(String text) {
        return OPERATORS.matcher(text).find()
                || words(text).stream().anyMatch(word -> word.startsWith("-"));
    }

    private static List<String> words(String text) {
        return Arrays.stream(WHITESPACE.split(text)).filter(word -> !word.isEmpty()).toList();
    }

    private static List<SortOptions> sort(SearchQuery.Sort sort) {
        List<SortOptions> options = new ArrayList<>();
        if (sort == SearchQuery.Sort.RELEVANCE) {
            options.add(
                    SortOptions.of(option -> option.score(score -> score.order(SortOrder.Desc))));
        }
        options.add(
                SortOptions.of(option ->
                        option.field(field -> field.field("createdAt").order(SortOrder.Desc))));
        options.add(
                SortOptions.of(
                        option -> option.field(field -> field.field("key").order(SortOrder.Asc))));
        return options;
    }

    private static Query term(String field, FieldValue value) {
        return Query.of(q -> q.term(term -> term.field(field).value(value)));
    }
}
