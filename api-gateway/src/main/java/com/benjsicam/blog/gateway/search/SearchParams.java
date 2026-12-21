package com.benjsicam.blog.gateway.search;

import com.benjsicam.blog.gateway.http.RecordId;
import com.benjsicam.blog.gateway.query.DateTime;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** The parameters of GET /search. */
public record SearchParams(
        @Parameter(
                        required = true,
                        description =
                                "Words to find, with typos forgiven and the last word completed; \"an exact"
                                        + " phrase\", -excluded, either | or, prefix*. 1 to "
                                        + SearchParams.Q_MAX_LENGTH
                                        + " characters.",
                        schema = @Schema(minLength = 1, maxLength = SearchParams.Q_MAX_LENGTH))
                @NotNull @Size(min = 1, max = SearchParams.Q_MAX_LENGTH) String q,
        @Parameter(description = "Only records of these types (every type by default)")
                List<SearchType> type,
        @Parameter(
                        description = "Only posts and comments by this user",
                        schema = @Schema(format = "uuid"))
                @RecordId
                String author,
        @Parameter(
                        description = "Only records created at or after this time",
                        schema = @Schema(format = "date-time"))
                @DateTime
                String from,
        @Parameter(
                        description = "Only records created before this time",
                        schema = @Schema(format = "date-time"))
                @DateTime
                String to,
        @Parameter(
                        description =
                                "relevance: the best matches first, then the newest; newest: the newest first",
                        schema = @Schema(allOf = SearchSortOrder.class, defaultValue = "relevance"))
                SearchSortOrder sort,
        @Parameter(
                        description = "The page size, between 1 and " + SearchParams.MAX_PAGE_SIZE,
                        schema =
                                @Schema(
                                        type = "integer",
                                        minimum = "1",
                                        maximum = "50",
                                        defaultValue = "20"))
                @Min(1) @Max(SearchParams.MAX_PAGE_SIZE) Integer first,
        @Parameter(
                        description =
                                "The page after this cursor (a previous page's pageInfo.endCursor)")
                String after) {

    /** The longest query. */
    public static final int Q_MAX_LENGTH = 200;

    /** The page size of a search without {@code first}, and the largest one. */
    public static final int DEFAULT_PAGE_SIZE = 20;

    public static final int MAX_PAGE_SIZE = 50;
}
