package com.benjsicam.blog.gateway.query;

import com.benjsicam.blog.proto.commons.PageInfo;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;

@Schema(name = "PageInfo")
public record PageInfoDto(
        @Schema(
                        description = "The cursor of the first record of the page",
                        requiredMode = RequiredMode.REQUIRED)
                String startCursor,
        @Schema(
                        description = "The cursor of the last record of the page",
                        requiredMode = RequiredMode.REQUIRED)
                String endCursor,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean hasNextPage,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean hasPreviousPage) {

    public static PageInfoDto from(PageInfo pageInfo) {
        return new PageInfoDto(
                pageInfo.getStartCursor(),
                pageInfo.getEndCursor(),
                pageInfo.getHasNextPage(),
                pageInfo.getHasPreviousPage());
    }
}
