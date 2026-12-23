package com.benjsicam.blog.gateway.posts;

import com.benjsicam.blog.gateway.http.ApiEnum;
import io.swagger.v3.oas.annotations.media.Schema;

/** The related records a post can embed. */
@Schema(name = "PostExpand", enumAsRef = true)
public enum PostExpand implements ApiEnum {
    AUTHOR("author");

    private final String value;

    PostExpand(String value) {
        this.value = value;
    }

    @Override
    public String value() {
        return value;
    }
}
