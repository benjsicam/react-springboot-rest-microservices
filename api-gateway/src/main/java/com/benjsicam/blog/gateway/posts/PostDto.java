package com.benjsicam.blog.gateway.posts;

import com.benjsicam.blog.gateway.users.PublicUserDto;
import com.benjsicam.blog.proto.post.Post;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;

/**
 * A post as the API answers it: with the id of its author, and the author itself with {@code
 * expand=author}.
 */
@Schema(name = "Post")
public record PostDto(
        @Schema(format = "uuid", requiredMode = RequiredMode.REQUIRED) String id,
        @Schema(requiredMode = RequiredMode.REQUIRED) String title,
        @Schema(requiredMode = RequiredMode.REQUIRED) String body,
        @Schema(
                        description = "Whether the post is out, or still a draft",
                        requiredMode = RequiredMode.REQUIRED)
                boolean published,
        @Schema(format = "uuid", requiredMode = RequiredMode.REQUIRED) String authorId,
        @JsonPropertyDescription("The author, with `expand=author`")
                @JsonInclude(JsonInclude.Include.NON_NULL)
                PublicUserDto author,
        @Schema(format = "date-time", requiredMode = RequiredMode.REQUIRED) String createdAt,
        @Schema(format = "date-time", requiredMode = RequiredMode.REQUIRED) String updatedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) int version) {

    /** A post of posts-svc, with its author if it was expanded. */
    public static PostDto from(Post post, PublicUserDto author) {
        return new PostDto(
                post.getId(),
                post.getTitle(),
                post.getBody(),
                post.getPublished(),
                post.getAuthor(),
                author,
                post.getCreatedAt(),
                post.getUpdatedAt(),
                post.getVersion());
    }

    public static PostDto from(Post post) {
        return from(post, null);
    }
}
