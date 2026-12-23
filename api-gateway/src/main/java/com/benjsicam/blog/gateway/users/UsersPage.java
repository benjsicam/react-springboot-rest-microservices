package com.benjsicam.blog.gateway.users;

import com.benjsicam.blog.gateway.query.PageInfoDto;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;

@Schema(name = "UsersPage")
public record UsersPage(
        @Schema(requiredMode = RequiredMode.REQUIRED) List<PublicUserDto> data,
        @Schema(requiredMode = RequiredMode.REQUIRED) PageInfoDto pageInfo) {}
