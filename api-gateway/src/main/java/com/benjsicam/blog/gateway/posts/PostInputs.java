package com.benjsicam.blog.gateway.posts;

import com.benjsicam.blog.gateway.query.Filters.BoolFilter;
import com.benjsicam.blog.gateway.query.Filters.DateTimeFilter;
import com.benjsicam.blog.gateway.query.Filters.IntFilter;
import com.benjsicam.blog.gateway.query.Filters.StringFilter;
import com.benjsicam.blog.gateway.query.Filters.UuidFilter;
import com.benjsicam.blog.gateway.query.QueryDocs;
import com.benjsicam.blog.gateway.query.SortOrder;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/** The bodies, filters, orders and query parameters of the post endpoints. */
public final class PostInputs {

    public static final int TITLE_MAX_LENGTH = 200;
    public static final int BODY_MAX_LENGTH = 20_000;

    /** The API's names of post fields that posts-svc names otherwise. */
    public static final Map<String, String> FIELD_NAMES = Map.of("authorId", "author");

    static final String WHERE =
            "A filter of the posts, as JSON, e.g. {\"published\":{\"equals\":true}}. Combined with q"
                    + " using AND.";
    static final String ORDER_BY =
            "The order of the posts, as JSON, e.g. [{\"createdAt\":\"desc\"}]";
    static final String EXPAND = "Related records to embed in each post";

    private PostInputs() {}

    @Schema(name = "CreatePostInput")
    public record CreatePostRequest(
            @Schema(
                            minLength = 1,
                            maxLength = TITLE_MAX_LENGTH,
                            requiredMode = RequiredMode.REQUIRED)
                    @NotNull @Size(min = 1, max = TITLE_MAX_LENGTH) String title,
            @Schema(maxLength = BODY_MAX_LENGTH, requiredMode = RequiredMode.REQUIRED)
                    @NotNull @Size(max = BODY_MAX_LENGTH) String body,
            @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull Boolean published) {}

    /** A change of a post: the fields it sets (a null field is left as it is). */
    @Schema(name = "UpdatePostInput")
    public record UpdatePostRequest(
            @Schema(minLength = 1, maxLength = TITLE_MAX_LENGTH)
                    @Size(min = 1, max = TITLE_MAX_LENGTH) String title,
            @Schema(maxLength = BODY_MAX_LENGTH) @Size(max = BODY_MAX_LENGTH) String body,
            Boolean published) {}

    @Schema(name = "PostWhereInput")
    public record PostWhereInput(
            @JsonProperty("AND") List<@Valid PostWhereInput> and,
            @JsonProperty("OR") List<@Valid PostWhereInput> or,
            @JsonProperty("NOT") List<@Valid PostWhereInput> not,
            @Valid UuidFilter id,
            @Valid StringFilter title,
            @Valid StringFilter body,
            @Valid BoolFilter published,
            @Valid UuidFilter authorId,
            @Valid DateTimeFilter createdAt,
            @Valid DateTimeFilter updatedAt,
            @Valid IntFilter version) {}

    @Schema(name = "PostOrderByInput")
    public record PostOrderByInput(
            SortOrder id,
            SortOrder title,
            SortOrder body,
            SortOrder published,
            SortOrder authorId,
            SortOrder createdAt,
            SortOrder updatedAt,
            SortOrder version) {}

    /** The parameters of the post lists. */
    public record PostsQuery(
            @Parameter(description = QueryDocs.Q) String q,
            @Parameter(
                            description = QueryDocs.FIRST,
                            schema = @Schema(type = "integer", minimum = "1", maximum = "100"))
                    @Min(1) Integer first,
            @Parameter(
                            description = QueryDocs.LAST,
                            schema = @Schema(type = "integer", minimum = "1", maximum = "100"))
                    @Min(1) Integer last,
            @Parameter(description = QueryDocs.BEFORE) String before,
            @Parameter(description = QueryDocs.AFTER) String after,
            @Parameter(description = EXPAND) List<PostExpand> expand,
            @Parameter(
                            description = WHERE,
                            content =
                                    @Content(
                                            mediaType = QueryDocs.JSON,
                                            schema =
                                                    @Schema(implementation = PostWhereInput.class)))
                    String where,
            @Parameter(
                            description = ORDER_BY,
                            content =
                                    @Content(
                                            mediaType = QueryDocs.JSON,
                                            array =
                                                    @ArraySchema(
                                                            schema =
                                                                    @Schema(
                                                                            implementation =
                                                                                    PostOrderByInput
                                                                                            .class))))
                    String orderBy) {}

    /** The parameters of GET /posts/count. */
    public record PostCountQuery(
            @Parameter(description = QueryDocs.Q) String q,
            @Parameter(
                            description = WHERE,
                            content =
                                    @Content(
                                            mediaType = QueryDocs.JSON,
                                            schema =
                                                    @Schema(implementation = PostWhereInput.class)))
                    String where) {}

    /** The {@code expand} parameter of the endpoints that answer one post. */
    public record PostExpandQuery(@Parameter(description = EXPAND) List<PostExpand> expand) {}
}
