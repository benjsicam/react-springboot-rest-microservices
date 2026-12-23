package com.benjsicam.blog.gateway.query;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;

@Schema(name = "Count")
public record CountDto(@Schema(requiredMode = RequiredMode.REQUIRED) int count) {}
