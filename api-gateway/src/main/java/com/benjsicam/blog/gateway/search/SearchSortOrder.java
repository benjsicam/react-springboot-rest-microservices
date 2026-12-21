package com.benjsicam.blog.gateway.search;

import com.benjsicam.blog.gateway.http.ApiEnum;
import com.benjsicam.blog.proto.search.SearchSort;
import io.swagger.v3.oas.annotations.media.Schema;

/** The order of search results. */
@Schema(name = "SearchSort", enumAsRef = true)
public enum SearchSortOrder implements ApiEnum {
    RELEVANCE("relevance", SearchSort.SEARCH_SORT_RELEVANCE),
    NEWEST("newest", SearchSort.SEARCH_SORT_NEWEST);

    private final String value;
    private final SearchSort sort;

    SearchSortOrder(String value, SearchSort sort) {
        this.value = value;
        this.sort = sort;
    }

    @Override
    public String value() {
        return value;
    }

    /** The order as search-svc names it. */
    public SearchSort sort() {
        return sort;
    }
}
