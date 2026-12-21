package com.benjsicam.blog.gateway.query;

import com.benjsicam.blog.gateway.http.ApiEnum;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Whether a text filter tells upper from lower case ({@code default}) or not ({@code insensitive}).
 */
@Schema(name = "QueryMode", enumAsRef = true)
public enum QueryMode implements ApiEnum {
    DEFAULT("default"),
    INSENSITIVE("insensitive");

    private final String value;

    QueryMode(String value) {
        this.value = value;
    }

    @Override
    public String value() {
        return value;
    }
}
