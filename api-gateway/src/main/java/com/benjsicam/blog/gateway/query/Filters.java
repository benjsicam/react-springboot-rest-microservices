package com.benjsicam.blog.gateway.query;

import com.benjsicam.blog.gateway.http.RecordId;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import java.util.List;

/**
 * The filters of the {@code where} inputs, one per type of field. They mirror Prisma Client's, and
 * are passed through to the microservices as they are, which translate them into SQL. Here they
 * only check what a client sent.
 */
public final class Filters {

    private Filters() {}

    @Schema(name = "UuidFilter")
    public record UuidFilter(
            @Schema(format = "uuid") @RecordId String equals,
            @ArraySchema(schema = @Schema(format = "uuid")) List<@RecordId String> in,
            @ArraySchema(schema = @Schema(format = "uuid")) List<@RecordId String> notIn,
            @Valid UuidFilter not) {}

    @Schema(name = "NestedStringFilter")
    public record NestedStringFilter(
            String equals,
            List<String> in,
            List<String> notIn,
            String lt,
            String lte,
            String gt,
            String gte,
            String contains,
            String startsWith,
            String endsWith,
            @Valid NestedStringFilter not) {}

    @Schema(name = "StringFilter")
    public record StringFilter(
            String equals,
            List<String> in,
            List<String> notIn,
            String lt,
            String lte,
            String gt,
            String gte,
            String contains,
            String startsWith,
            String endsWith,
            @Valid NestedStringFilter not,
            QueryMode mode) {}

    @Schema(name = "IntFilter")
    public record IntFilter(
            Integer equals,
            List<Integer> in,
            List<Integer> notIn,
            Integer lt,
            Integer lte,
            Integer gt,
            Integer gte,
            @Valid IntFilter not) {}

    @Schema(name = "BoolFilter")
    public record BoolFilter(Boolean equals, @Valid BoolFilter not) {}

    @Schema(name = "DateTimeFilter")
    public record DateTimeFilter(
            @Schema(format = "date-time") @DateTime String equals,
            @ArraySchema(schema = @Schema(format = "date-time")) List<@DateTime String> in,
            @ArraySchema(schema = @Schema(format = "date-time")) List<@DateTime String> notIn,
            @Schema(format = "date-time") @DateTime String lt,
            @Schema(format = "date-time") @DateTime String lte,
            @Schema(format = "date-time") @DateTime String gt,
            @Schema(format = "date-time") @DateTime String gte,
            @Valid DateTimeFilter not) {}
}
