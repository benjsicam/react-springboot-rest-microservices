package com.benjsicam.blog.gateway.http;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The body of every error response: a {@code code} for programs, a {@code message} for people, and for unexpected
 * errors the id of the request, to quote when reporting it.
 */
@Schema(name = "Error", description = "The body of every error response")
public record ErrorBody(
        @Schema(example = "400", requiredMode = Schema.RequiredMode.REQUIRED) int statusCode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
                @JsonPropertyDescription("What went wrong, for programs")
                ErrorCode code,
        @Schema(
                        description =
                                "What went wrong, for people: one message, or one per invalid field",
                        oneOf = {String.class, String[].class},
                        requiredMode = Schema.RequiredMode.REQUIRED)
                Object message,
        @Schema(description = "The id of the request, to quote when reporting an unexpected error")
                @JsonInclude(JsonInclude.Include.NON_NULL)
                String requestId) {}
