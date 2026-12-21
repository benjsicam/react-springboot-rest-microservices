package com.benjsicam.blog.gateway.users;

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
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.util.List;

/** The filters, orders and query parameters of the user lists. */
public final class UserInputs {

    static final String WHERE =
            "A filter of the users, as JSON, e.g. {\"age\":{\"gte\":30}}. Combined with q using AND.";
    static final String ORDER_BY =
            "The order of the users, as JSON, e.g. [{\"createdAt\":\"desc\"}]";

    private UserInputs() {}

    @Schema(name = "UserWhereInput")
    public record UserWhereInput(
            @JsonProperty("AND") List<@Valid UserWhereInput> and,
            @JsonProperty("OR") List<@Valid UserWhereInput> or,
            @JsonProperty("NOT") List<@Valid UserWhereInput> not,
            @Valid UuidFilter id,
            @Valid StringFilter name,
            @Valid IntFilter age,
            @Valid DateTimeFilter createdAt,
            @Valid DateTimeFilter updatedAt,
            @Valid IntFilter version) {}

    @Schema(name = "UserOrderByInput")
    public record UserOrderByInput(
            SortOrder id,
            SortOrder name,
            SortOrder age,
            SortOrder createdAt,
            SortOrder updatedAt,
            SortOrder version) {}

    /** The parameters of GET /users. */
    public record UsersQuery(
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
                                                                                    UserOrderByInput
                                                                                            .class))))
                    String orderBy,
            @Parameter(
                            description = WHERE,
                            content =
                                    @Content(
                                            mediaType = QueryDocs.JSON,
                                            schema =
                                                    @Schema(implementation = UserWhereInput.class)))
                    String where) {}

    /** The parameters of GET /users/count. */
    public record UserCountQuery(
            @Parameter(description = QueryDocs.Q) String q,
            @Parameter(
                            description = WHERE,
                            content =
                                    @Content(
                                            mediaType = QueryDocs.JSON,
                                            schema =
                                                    @Schema(implementation = UserWhereInput.class)))
                    String where) {}
}
