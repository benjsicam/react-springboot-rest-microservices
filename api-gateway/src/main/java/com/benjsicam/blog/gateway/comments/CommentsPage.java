package com.benjsicam.blog.gateway.comments;

import com.benjsicam.blog.gateway.query.PageInfoDto;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;

@Schema(name = "CommentsPage")
public record CommentsPage(
        @Schema(requiredMode = RequiredMode.REQUIRED) List<CommentDto> data,
        @Schema(requiredMode = RequiredMode.REQUIRED) PageInfoDto pageInfo) {}
