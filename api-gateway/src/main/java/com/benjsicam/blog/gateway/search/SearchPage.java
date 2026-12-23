package com.benjsicam.blog.gateway.search;

import com.benjsicam.blog.gateway.query.PageInfoDto;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;

@Schema(name = "SearchPage", description = "A page of search results")
public record SearchPage(
        @Schema(requiredMode = RequiredMode.REQUIRED) List<SearchResultDto> data,
        @Schema(requiredMode = RequiredMode.REQUIRED) PageInfoDto pageInfo,
        @Schema(
                        requiredMode = RequiredMode.REQUIRED,
                        description = "How many records the query finds in all")
                long totalCount) {}
