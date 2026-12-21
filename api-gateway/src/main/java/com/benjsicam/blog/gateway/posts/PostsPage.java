package com.benjsicam.blog.gateway.posts;

import com.benjsicam.blog.gateway.query.PageInfoDto;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;

@Schema(name = "PostsPage")
public record PostsPage(
        @Schema(requiredMode = RequiredMode.REQUIRED) List<PostDto> data,
        @Schema(requiredMode = RequiredMode.REQUIRED) PageInfoDto pageInfo) {}
