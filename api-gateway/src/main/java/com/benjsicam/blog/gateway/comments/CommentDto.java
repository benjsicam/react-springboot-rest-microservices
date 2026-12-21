package com.benjsicam.blog.gateway.comments;

import com.benjsicam.blog.gateway.posts.PostDto;
import com.benjsicam.blog.gateway.users.PublicUserDto;
import com.benjsicam.blog.proto.comment.Comment;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;

/**
 * A comment as the API answers it: with the ids of its author and post, and those records with
 * {@code expand}.
 */
@Schema(name = "Comment")
public record CommentDto(
        @Schema(format = "uuid", requiredMode = RequiredMode.REQUIRED) String id,
        @Schema(requiredMode = RequiredMode.REQUIRED) String text,
        @Schema(format = "uuid", requiredMode = RequiredMode.REQUIRED) String authorId,
        @JsonPropertyDescription("The author, with `expand=author`")
                @JsonInclude(JsonInclude.Include.NON_NULL)
                PublicUserDto author,
        @Schema(format = "uuid", requiredMode = RequiredMode.REQUIRED) String postId,
        @JsonPropertyDescription("The post, with `expand=post`")
                @JsonInclude(JsonInclude.Include.NON_NULL)
                PostDto post,
        @Schema(format = "date-time", requiredMode = RequiredMode.REQUIRED) String createdAt,
        @Schema(format = "date-time", requiredMode = RequiredMode.REQUIRED) String updatedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) int version) {

    /** A comment of comments-svc, with its author and post if they were expanded. */
    public static CommentDto from(Comment comment, PublicUserDto author, PostDto post) {
        return new CommentDto(
                comment.getId(),
                comment.getText(),
                comment.getAuthor(),
                author,
                comment.getPost(),
                post,
                comment.getCreatedAt(),
                comment.getUpdatedAt(),
                comment.getVersion());
    }

    public static CommentDto from(Comment comment) {
        return from(comment, null, null);
    }
}
