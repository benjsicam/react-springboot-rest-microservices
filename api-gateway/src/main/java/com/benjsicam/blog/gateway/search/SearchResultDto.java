package com.benjsicam.blog.gateway.search;

import com.benjsicam.blog.gateway.comments.CommentDto;
import com.benjsicam.blog.gateway.posts.PostDto;
import com.benjsicam.blog.gateway.users.PublicUserDto;
import com.benjsicam.blog.proto.search.Highlight;
import com.benjsicam.blog.proto.search.HighlightPart;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;

@Schema(name = "SearchResult", description = "A record the search found, with what of it matched")
@JsonInclude(Include.NON_NULL)
public record SearchResultDto(
        @Schema(requiredMode = RequiredMode.REQUIRED) SearchType type,
        @Schema(
                        requiredMode = RequiredMode.REQUIRED,
                        description = "How well the record matches the query")
                float score,
        @Schema(
                        requiredMode = RequiredMode.REQUIRED,
                        description = "The after of the results that follow this one")
                String cursor,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<HighlightDto> highlights,
        @JsonPropertyDescription("The post, with its author, when type is post") PostDto post,
        @JsonPropertyDescription("The comment, with its author and its post, when type is comment")
                CommentDto comment,
        @JsonPropertyDescription("The user, when type is user") PublicUserDto user) {

    @Schema(
            name = "Highlight",
            description =
                    "The text of a field around what the query matched: a title or name whole, a body or comment"
                            + " cut to about 160 characters")
    public record HighlightDto(
            @Schema(
                            requiredMode = RequiredMode.REQUIRED,
                            allowableValues = {"title", "body", "text", "name"})
                    String field,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<HighlightPartDto> parts) {

        static HighlightDto from(Highlight highlight) {
            return new HighlightDto(
                    highlight.getField(),
                    highlight.getPartsList().stream().map(HighlightPartDto::from).toList());
        }
    }

    @Schema(
            name = "HighlightPart",
            description = "A part of a field's text, which the query matched or not")
    public record HighlightPartDto(
            @Schema(requiredMode = RequiredMode.REQUIRED) String text,
            @Schema(
                            requiredMode = RequiredMode.REQUIRED,
                            description = "Whether the query matched this part")
                    boolean match) {

        static HighlightPartDto from(HighlightPart part) {
            return new HighlightPartDto(part.getText(), part.getMatch());
        }
    }
}
