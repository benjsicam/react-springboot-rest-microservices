package com.benjsicam.blog.gateway.comments;

import com.benjsicam.blog.gateway.http.RecordId;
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

/** The bodies, filters, orders and query parameters of the comment endpoints. */
public final class CommentInputs {

    public static final int TEXT_MAX_LENGTH = 2000;

    /** The API's names of comment fields that comments-svc names otherwise. */
    public static final Map<String, String> FIELD_NAMES =
            Map.of("authorId", "author", "postId", "post");

    static final String WHERE =
            "A filter of the comments, as JSON, e.g. {\"text\":{\"contains\":\"thanks\"}}. Combined"
                    + " with q using AND.";
    static final String ORDER_BY =
            "The order of the comments, as JSON, e.g. [{\"createdAt\":\"asc\"}]";
    static final String EXPAND = "Related records to embed in each comment";

    private CommentInputs() {}

    @Schema(name = "CreateCommentInput")
    public record CreateCommentRequest(
            @Schema(
                            minLength = 1,
                            maxLength = TEXT_MAX_LENGTH,
                            requiredMode = RequiredMode.REQUIRED)
                    @NotNull @Size(min = 1, max = TEXT_MAX_LENGTH) String text,
            @Schema(
                            format = "uuid",
                            description = "The post to comment on",
                            requiredMode = RequiredMode.REQUIRED)
                    @NotNull @RecordId
                    String postId) {}

    @Schema(name = "UpdateCommentInput")
    public record UpdateCommentRequest(
            @Schema(minLength = 1, maxLength = TEXT_MAX_LENGTH)
                    @Size(min = 1, max = TEXT_MAX_LENGTH) String text) {}

    @Schema(name = "CommentWhereInput")
    public record CommentWhereInput(
            @JsonProperty("AND") List<@Valid CommentWhereInput> and,
            @JsonProperty("OR") List<@Valid CommentWhereInput> or,
            @JsonProperty("NOT") List<@Valid CommentWhereInput> not,
            @Valid UuidFilter id,
            @Valid StringFilter text,
            @Valid UuidFilter authorId,
            @Valid UuidFilter postId,
            @Valid DateTimeFilter createdAt,
            @Valid DateTimeFilter updatedAt,
            @Valid IntFilter version) {}

    @Schema(name = "CommentOrderByInput")
    public record CommentOrderByInput(
            SortOrder id,
            SortOrder text,
            SortOrder authorId,
            SortOrder postId,
            SortOrder createdAt,
            SortOrder updatedAt,
            SortOrder version) {}

    /** The parameters of the comment lists. */
    public record CommentsQuery(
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
            @Parameter(description = EXPAND) List<CommentExpand> expand,
            @Parameter(
                            description = WHERE,
                            content =
                                    @Content(
                                            mediaType = QueryDocs.JSON,
                                            schema =
                                                    @Schema(
                                                            implementation =
                                                                    CommentWhereInput.class)))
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
                                                                                    CommentOrderByInput
                                                                                            .class))))
                    String orderBy) {}

    /** The parameters of GET /comments/count. */
    public record CommentCountQuery(
            @Parameter(description = QueryDocs.Q) String q,
            @Parameter(
                            description = WHERE,
                            content =
                                    @Content(
                                            mediaType = QueryDocs.JSON,
                                            schema =
                                                    @Schema(
                                                            implementation =
                                                                    CommentWhereInput.class)))
                    String where) {}

    /** The {@code expand} parameter of the endpoints that answer one comment. */
    public record CommentExpandQuery(@Parameter(description = EXPAND) List<CommentExpand> expand) {}
}
