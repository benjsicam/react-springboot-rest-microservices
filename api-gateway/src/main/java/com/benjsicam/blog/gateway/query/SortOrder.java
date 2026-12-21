package com.benjsicam.blog.gateway.query;

import com.benjsicam.blog.gateway.http.ApiEnum;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "SortOrder", enumAsRef = true)
public enum SortOrder implements ApiEnum {
    ASC("asc"),
    DESC("desc");

    private final String value;

    SortOrder(String value) {
        this.value = value;
    }

    @Override
    public String value() {
        return value;
    }
}
